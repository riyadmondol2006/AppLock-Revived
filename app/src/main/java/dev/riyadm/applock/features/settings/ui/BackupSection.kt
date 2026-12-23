package dev.riyadm.applock.features.settings.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.riyadm.applock.R
import dev.riyadm.applock.data.repository.AppLockRepository
import dev.riyadm.applock.data.repository.BackupRepository
import kotlinx.coroutines.launch

private const val TAG = "BackupSection"

@Composable
fun BackupSection(
    repository: AppLockRepository,
    snackbarHostState: SnackbarHostState,
    onImported: (BackupRepository.ImportResult) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appContext = context.applicationContext
    // Belongs to the settings page, so the work outlives the lock screen shown over it.
    val model: BackupViewModel = viewModel { BackupViewModel(appContext, repository) }
    val currentOnImported by rememberUpdatedState(onImported)
    val busy = model.busy
    val haptics = rememberSettingsHaptics()

    var showExportDialog by remember { mutableStateOf(false) }
    // Whether the export in progress has a password. Saved, unlike the password itself, which the
    // model holds.
    var exportEncrypted by rememberSaveable { mutableStateOf(false) }
    // Encrypted file waiting for its password. Saved, because coming back from the file picker
    // puts the lock screen on top and this section leaves the screen until it is unlocked.
    var pendingImport by rememberSaveable { mutableStateOf<Uri?>(null) }
    var wrongPasswordCount by rememberSaveable { mutableIntStateOf(0) }

    fun showMessage(message: String, long: Boolean = false) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(
                message = message,
                withDismissAction = long,
                duration = if (long) SnackbarDuration.Long else SnackbarDuration.Short
            )
        }
    }

    fun showOutcome(outcome: BackupOutcome) {
        when (outcome) {
            is BackupOutcome.Exported -> {
                haptics.confirm()
                showMessage(
                    context.getString(
                        if (outcome.encrypted) R.string.backup_export_success_encrypted
                        else R.string.settings_backup_export_success
                    )
                )
            }

            is BackupOutcome.ExportFailed -> {
                val e = outcome.error
                Log.e(TAG, "Export failed", e)
                haptics.reject()
                showMessage(
                    context.getString(
                        R.string.settings_backup_export_failed,
                        e.localizedMessage ?: e.javaClass.simpleName
                    ),
                    long = true
                )
            }

            BackupOutcome.ExportInterrupted ->
                showMessage(context.getString(R.string.backup_export_interrupted), long = true)

            is BackupOutcome.Imported -> {
                pendingImport = null
                wrongPasswordCount = 0
                haptics.confirm()
                currentOnImported(outcome.result)
            }

            is BackupOutcome.PasswordRequired -> {
                wrongPasswordCount = 0
                pendingImport = outcome.uri
            }

            BackupOutcome.WrongPassword -> wrongPasswordCount++

            is BackupOutcome.ImportFailed -> {
                val e = outcome.error
                Log.e(TAG, "Import failed", e)
                pendingImport = null
                haptics.reject()
                val message = when {
                    e is IllegalArgumentException && e.message?.contains("newer") == true ->
                        context.getString(R.string.settings_backup_import_newer_version)

                    e is IllegalArgumentException ->
                        context.getString(R.string.settings_backup_import_invalid)

                    else -> context.getString(
                        R.string.settings_backup_import_failed,
                        e.localizedMessage ?: e.javaClass.simpleName
                    )
                }
                showMessage(message, long = true)
            }
        }
    }

    // Results are only taken while this page is in front. One that arrives under the lock screen
    // (or while it slides in) would be shown to nobody, so it waits in the model until then.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(model, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { model.outcome }.collect {
                model.takeOutcome()?.let(::showOutcome)
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BackupRepository.MIME_TYPE)
    ) { uri ->
        val password = model.takeExportPassword()
        val wantedEncryption = exportEncrypted
        exportEncrypted = false
        if (uri == null) {
            password?.fill('\u0000')
            return@rememberLauncherForActivityResult
        }
        if (wantedEncryption && password == null) {
            // App Lock was closed by the system while the file picker was open and the password is
            // gone (it is never saved). Don't silently write an unencrypted file instead.
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
            model.report(BackupOutcome.ExportInterrupted)
            return@rememberLauncherForActivityResult
        }
        model.export(uri, password)
    }

    fun runImport(uri: Uri, password: CharArray?) = model.import(uri, password)

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) runImport(uri, null)
    }

    fun launchExport(password: CharArray?) {
        showExportDialog = false
        model.holdExportPassword(password)
        exportEncrypted = password != null
        try {
            exportLauncher.launch(
                if (password != null) BackupRepository.SUGGESTED_ENCRYPTED_FILE_NAME
                else BackupRepository.SUGGESTED_FILE_NAME
            )
        } catch (_: ActivityNotFoundException) {
            model.holdExportPassword(null)
            exportEncrypted = false
            showMessage(context.getString(R.string.settings_backup_no_file_picker), long = true)
        }
    }

    if (showExportDialog) {
        ExportProtectionDialog(
            onEncrypt = { launchExport(it) },
            onExportPlain = { launchExport(null) },
            onDismiss = { showExportDialog = false }
        )
    }

    pendingImport?.let { uri ->
        ImportPasswordDialog(
            busy = busy,
            wrongPassword = wrongPasswordCount,
            onSubmit = { runImport(uri, it) },
            onDismiss = {
                pendingImport = null
                wrongPasswordCount = 0
            }
        )
    }

    SettingsGroup(
        title = stringResource(R.string.settings_section_backup),
        footer = stringResource(R.string.settings_backup_footer)
    ) {
        item { shapes ->
            ActionSettingItem(
                shapes = shapes,
                icon = Icons.Rounded.FileUpload,
                title = stringResource(R.string.settings_backup_export_title),
                summary = stringResource(R.string.backup_export_desc_recommend),
                enabled = !busy,
                accent = SettingsAccent.Secondary,
                onClick = { showExportDialog = true }
            )
        }
        item { shapes ->
            ActionSettingItem(
                shapes = shapes,
                icon = Icons.Rounded.FileDownload,
                title = stringResource(R.string.settings_backup_import_title),
                summary = stringResource(R.string.settings_backup_import_desc),
                enabled = !busy,
                accent = SettingsAccent.Secondary,
                onClick = {
                    try {
                        importLauncher.launch(
                            arrayOf(BackupRepository.MIME_TYPE, "text/*", "application/octet-stream")
                        )
                    } catch (_: ActivityNotFoundException) {
                        showMessage(context.getString(R.string.settings_backup_no_file_picker), long = true)
                    }
                }
            )
        }
    }
}
