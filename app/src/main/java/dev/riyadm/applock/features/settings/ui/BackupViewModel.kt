package dev.riyadm.applock.features.settings.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.BackupCrypto
import dev.riyadm.applock.data.repository.BackupRepository
import dev.riyadm.applock.features.notifications.LockedAppNotificationListener
import dev.riyadm.applock.services.keepalive.KeepAliveSettings
import dev.riyadm.applock.ui.theme.AppearanceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How an export or import ended. */
internal sealed interface BackupOutcome {
    data class Exported(val encrypted: Boolean) : BackupOutcome
    data class ExportFailed(val error: Throwable) : BackupOutcome

    /** The password for an encrypted export was lost before the file could be written. */
    data object ExportInterrupted : BackupOutcome

    data class Imported(val result: BackupRepository.ImportResult) : BackupOutcome

    /** The file is encrypted; the import has to be run again with its password. */
    data class PasswordRequired(val uri: Uri) : BackupOutcome
    data object WrongPassword : BackupOutcome
    data class ImportFailed(val error: Throwable) : BackupOutcome
}

/**
 * Runs backup exports and imports for the settings page it belongs to. Coming back from the file
 * picker puts the lock screen on top, which takes the backup section off screen in the middle of
 * the work. Here the work goes on, and its [outcome] waits until the section is back to show it.
 */
internal class BackupViewModel(
    private val context: Context,
    private val repository: AppLockRepository
) : ViewModel() {

    private val backup = BackupRepository(context, repository)

    var busy by mutableStateOf(false)
        private set

    var outcome by mutableStateOf<BackupOutcome?>(null)
        private set

    /** Hands [outcome] to the screen that is about to show it. */
    fun takeOutcome(): BackupOutcome? = outcome.also { outcome = null }

    fun report(outcome: BackupOutcome) {
        this.outcome = outcome
    }

    /**
     * Password for the export whose file is being picked. Kept here, in memory only, because the
     * settings page is rebuilt when the phone is turned while the file picker is open.
     */
    private var exportPassword: CharArray? = null

    /** Keeps [password] until [takeExportPassword]; null for a plain file. */
    fun holdExportPassword(password: CharArray?) {
        exportPassword?.fill('\u0000')
        exportPassword = password
    }

    /** Hands over the held password. Whoever takes it has to wipe it. */
    fun takeExportPassword(): CharArray? = exportPassword.also { exportPassword = null }

    // Left while the file picker was still open.
    override fun onCleared() = holdExportPassword(null)

    /** Writes the backup to [uri]. [password] is wiped once it was used. */
    fun export(uri: Uri, password: CharArray?) {
        val encrypted = password != null
        busy = true
        viewModelScope.launch {
            val result = runCatching {
                // Wiped out here, so that it also happens when the page is left before the
                // background thread gets to it.
                try {
                    withContext(Dispatchers.IO) { backup.export(uri, password) }
                } finally {
                    password?.fill('\u0000')
                }
            }
            busy = false
            outcome = result.fold(
                onSuccess = { BackupOutcome.Exported(encrypted) },
                onFailure = { BackupOutcome.ExportFailed(it) }
            )
        }
    }

    /** Reads the backup at [uri]. [password] is wiped once it was used. */
    fun import(uri: Uri, password: CharArray?) {
        busy = true
        viewModelScope.launch {
            // Not cancellable: once the file is being written into the settings, they also have
            // to be applied, even when the user leaves the page meanwhile.
            val result = withContext(NonCancellable) {
                runCatching {
                    val imported = withContext(Dispatchers.IO) {
                        try {
                            backup.import(uri, password)
                        } finally {
                            password?.fill('\u0000')
                        }
                    }
                    applyImportedSettings(context, repository)
                    imported
                }
            }
            busy = false
            outcome = result.fold(
                onSuccess = { BackupOutcome.Imported(it) },
                onFailure = { e ->
                    when (e) {
                        is BackupRepository.PasswordRequiredException -> BackupOutcome.PasswordRequired(uri)
                        is BackupCrypto.WrongPasswordException -> BackupOutcome.WrongPassword
                        else -> BackupOutcome.ImportFailed(e)
                    }
                }
            )
        }
    }
}

/** Puts freshly imported settings to work: the theme, the detection method and its services. */
private fun applyImportedSettings(context: Context, repository: AppLockRepository) {
    AppearanceSettings.load(repository)
    applyBackend(context, repository, repository.getBackendImplementation())
    // The notification listener unbinds itself while nothing needs it; an import that turns one
    // of its features on has to bring it back, as the switches in the settings do.
    if (repository.isHideLockedNotificationsEnabled() || KeepAliveSettings.isListenerHostEnabled(context)) {
        LockedAppNotificationListener.requestRebindIfPossible(context)
    }
}
