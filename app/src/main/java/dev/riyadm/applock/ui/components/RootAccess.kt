package dev.riyadm.applock.ui.components

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.BackendImplementation
import dev.riyadm.applock.root.RootConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Asks for root and explains what to do when it isn't given. See [rememberRootRequester]. */
@Stable
class RootRequester internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onGranted: () -> Unit,
) {
    /** Waiting for the root manager (or the user in front of its prompt). */
    var isWaiting by mutableStateOf(false)
        private set

    internal var failure by mutableStateOf<RootConnection.State?>(null)
        private set

    fun request() {
        if (isWaiting) return
        isWaiting = true
        scope.launch {
            val result = try {
                RootConnection.request(context)
            } finally {
                isWaiting = false
            }
            failure = null
            when (result) {
                RootConnection.State.CONNECTED -> onGranted()
                RootConnection.State.IDLE, RootConnection.State.CONNECTING -> Unit
                RootConnection.State.LOST -> failure = RootConnection.State.FAILED
                RootConnection.State.NO_SU,
                RootConnection.State.DENIED,
                RootConnection.State.FAILED -> failure = result
            }
        }
    }

    internal fun dismiss() {
        failure = null
    }
}

/**
 * A [RootRequester] that calls [onGranted] once root works and shows the explanation otherwise.
 * If the screen goes away before root became the detection method, the connection is dropped.
 */
@Composable
fun rememberRootRequester(onGranted: () -> Unit): RootRequester {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val currentOnGranted by rememberUpdatedState(onGranted)
    val requester = remember { RootRequester(context, scope) { currentOnGranted() } }

    // KernelSU and APatch never ask: the user allows the app in the manager and comes back.
    // Not after a denial, which would bring the manager's prompt up again and again.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (requester.failure == RootConnection.State.NO_SU) requester.request()
    }
    DisposableEffect(Unit) {
        onDispose {
            if (context.appLockRepository().getBackendImplementation() != BackendImplementation.ROOT) {
                RootConnection.disconnect()
            }
        }
    }

    requester.failure?.let { failure ->
        RootAccessDialog(
            failure = failure,
            onRetry = requester::request,
            onDismiss = requester::dismiss
        )
    }
    return requester
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RootAccessDialog(
    failure: RootConnection.State,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val manager = remember { findRootManager(context) }
    val (title, text, hint) = when (failure) {
        RootConnection.State.DENIED -> Triple(
            R.string.root_dialog_denied_title,
            R.string.root_dialog_denied_text,
            R.string.root_dialog_denied_hint
        )

        RootConnection.State.FAILED -> Triple(
            R.string.root_dialog_failed_title,
            R.string.root_dialog_failed_text,
            R.string.root_dialog_failed_hint
        )

        else -> Triple(
            R.string.root_dialog_no_su_title,
            R.string.root_dialog_no_su_text,
            R.string.root_dialog_no_su_hint
        )
    }
    ExpressivePermissionDialog(
        icon = Icons.Rounded.Tag,
        iconShape = MaterialShapes.SoftBurst,
        title = stringResource(title),
        text = stringResource(text),
        supportingText = stringResource(hint),
        confirmText = stringResource(R.string.root_dialog_retry),
        onConfirm = onRetry,
        onDismiss = onDismiss,
        extraContent = if (manager != null && failure != RootConnection.State.FAILED) {
            {
                FilledTonalButton(
                    onClick = { openRootManager(context, manager.launchIntent) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(ButtonDefaults.IconSize)
                    )
                    Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                    Text(stringResource(R.string.root_dialog_open_manager, manager.label))
                }
            }
        } else null
    )
}

private class RootManager(val label: String, val launchIntent: Intent)

/** Root managers under their usual package names; a renamed (hidden) one isn't found. */
private val ROOT_MANAGERS = listOf(
    "me.weishu.kernelsu",
    "com.rifsxd.ksunext",
    "com.sukisu.ultra",
    "me.bmax.apatch",
    "com.topjohnwu.magisk",
)

private fun findRootManager(context: Context): RootManager? = ROOT_MANAGERS.firstNotNullOfOrNull { name ->
    try {
        val pm = context.packageManager
        pm.getLaunchIntentForPackage(name)?.let { intent ->
            RootManager(pm.getApplicationLabel(pm.getApplicationInfo(name, 0)).toString(), intent)
        }
    } catch (_: Exception) {
        null
    }
}

private fun openRootManager(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Log.w("RootAccess", "Unable to open the root manager", e)
    }
}
