package dev.riyadm.applock.features.face.ui

import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.appLockRepository
import dev.riyadm.applock.data.repository.PreferencesRepository
import dev.riyadm.applock.features.face.FaceCheck
import dev.riyadm.applock.features.face.FaceReading
import dev.riyadm.applock.features.face.FaceScan
import dev.riyadm.applock.features.face.FaceTemplate
import dev.riyadm.applock.features.face.FaceTemplateStore
import dev.riyadm.applock.ui.motion.rememberAppHaptics
import kotlinx.coroutines.delay

/** Runs a [FaceCheck] against [template], or against the saved face. */
private class FaceCheckReader(context: Context, private val template: FaceTemplate?) :
    FaceScan.Reader<FaceCheck.State> {
    private val store = FaceTemplateStore(context)
    private lateinit var saved: FaceTemplate
    private var check: FaceCheck? = null

    @Volatile
    var isDark = false
        private set

    override fun prepare() {
        saved = template ?: store.load() ?: throw IllegalStateException("No saved face")
    }

    // The time runs from the first picture: some cameras take seconds to start.
    private fun check(now: Long) = check ?: FaceCheck(saved, startedAt = now).also { check = it }

    override fun wantsIdentity(reading: FaceReading, now: Long) = check(now).wantsIdentity(reading, now)

    override fun onPicture(reading: FaceReading?, now: Long): FaceCheck.State {
        isDark = reading == null || reading.brightness < FILL_LIGHT_BELOW
        return check(now).onPicture(reading, now)
    }

    private companion object {
        const val FILL_LIGHT_BELOW = 60f
    }
}

/**
 * The front camera looks for the owner: their face, with open eyes, and one blink.
 *
 * @param appName what is unlocked, as far as it is known yet
 * @param fallbackAlways the credential is offered all the time, not only once the check has failed
 * @param onFallback leaves without a confirmed face; `failed` if the check had its chance
 * @param template checks against this instead of the saved face
 * @param onAttempt a look begins, the first one or after "Try again"
 * @param staysOpen a failed check waits for the user; otherwise it leaves by itself after a while
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FaceCheckScreen(
    appName: String?,
    fallbackAlways: Boolean,
    onPassed: () -> Unit,
    onFallback: (failed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    title: String = stringResource(
        R.string.unlock_app_title,
        appName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.this_app)
    ),
    fallbackLabel: String = credentialLabel(),
    template: FaceTemplate? = null,
    onAttempt: () -> Unit = {},
    staysOpen: Boolean = false
) {
    var attempt by remember { mutableIntStateOf(0) }
    key(attempt) {
        FaceCheckAttempt(
            title = title,
            fallbackAlways = fallbackAlways,
            hadChance = attempt > 0,
            onPassed = onPassed,
            onFallback = onFallback,
            onRetry = { attempt++ },
            fallbackLabel = fallbackLabel,
            template = template,
            onAttempt = onAttempt,
            staysOpen = staysOpen,
            modifier = modifier
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FaceCheckAttempt(
    title: String,
    fallbackAlways: Boolean,
    hadChance: Boolean,
    onPassed: () -> Unit,
    onFallback: (failed: Boolean) -> Unit,
    onRetry: () -> Unit,
    fallbackLabel: String,
    template: FaceTemplate?,
    onAttempt: () -> Unit,
    staysOpen: Boolean,
    modifier: Modifier
) {
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    var state by remember { mutableStateOf(FaceCheck.State.SEARCHING) }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var fillLight by remember { mutableStateOf(false) }
    val passed by rememberUpdatedState(onPassed)

    LifecycleResumeEffect(Unit) {
        val reader = FaceCheckReader(context, template)
        lateinit var scan: FaceScan<FaceCheck.State>
        scan = FaceScan(
            context, reader,
            onUpdate = { next, bitmap ->
                if (!state.isFinal) {
                    picture = bitmap.asImageBitmap()
                    if (reader.isDark && next != FaceCheck.State.SEARCHING) fillLight = true
                    state = next
                    if (next.isFinal) scan.stop()
                    if (next == FaceCheck.State.PASSED) {
                        haptics.confirm()
                        passed()
                    } else if (next == FaceCheck.State.FAILED) {
                        haptics.reject()
                    }
                }
            },
            onUnavailable = {
                unavailable = true
                state = FaceCheck.State.FAILED
                scan.stop()
            }
        )
        if (!state.isFinal) {
            onAttempt()
            scan.start()
        }
        onPauseOrDispose { scan.stop() }
    }

    val failed = state == FaceCheck.State.FAILED
    val leave by rememberUpdatedState(onFallback)
    if (failed && !staysOpen) {
        LaunchedEffect(Unit) {
            delay(LEAVE_AFTER_MS)
            leave(true)
        }
    }
    val colors = MaterialTheme.colorScheme
    FaceScreenLayout(
        fillLight = fillLight && !failed,
        modifier = modifier,
        viewfinder = { size ->
            FaceViewfinder(
                picture = picture,
                ringColor = when (state) {
                    FaceCheck.State.FAILED, FaceCheck.State.NOT_RECOGNISED -> colors.error
                    FaceCheck.State.BLINK, FaceCheck.State.PASSED -> colors.primary
                    else -> colors.outline
                },
                progress = null,
                modifier = size
            )
        }
    ) {
        Spacer(Modifier.height(24.dp))
        Text(title, style = MaterialTheme.typography.titleLargeEmphasized, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(if (unavailable) R.string.face_check_unavailable else state.message),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            // Two lines are always there, so that the buttons stay where they are.
            minLines = 2,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
        )
        Spacer(Modifier.height(24.dp))
        if (failed && !unavailable) {
            Button(
                onClick = onRetry,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ButtonDefaults.MediumContainerHeight)
            ) { Text(stringResource(R.string.face_check_again)) }
            Spacer(Modifier.height(8.dp))
        }
        val offered = fallbackAlways || failed || hadChance
        TextButton(onClick = { onFallback(failed || hadChance) }, shapes = ButtonDefaults.shapes()) {
            Text(if (offered) fallbackLabel else stringResource(R.string.cancel_button))
        }
    }
}

/** How long a failed check waits for "Try again". */
private const val LEAVE_AFTER_MS = 30_000L

private val FaceCheck.State.message: Int
    get() = when (this) {
        FaceCheck.State.SEARCHING, FaceCheck.State.RECOGNISING, FaceCheck.State.NO_FACE -> R.string.face_check_look
        FaceCheck.State.TOO_FAR -> R.string.face_hint_closer
        FaceCheck.State.TOO_DARK -> R.string.face_hint_dark
        FaceCheck.State.NOT_FRONTAL -> R.string.face_hint_straight
        FaceCheck.State.NOT_RECOGNISED -> R.string.face_check_unknown
        FaceCheck.State.EYES_CLOSED -> R.string.face_hint_open_eyes
        FaceCheck.State.BLINK -> R.string.face_check_blink
        FaceCheck.State.PASSED -> R.string.face_check_passed
        FaceCheck.State.FAILED -> R.string.face_check_failed
    }

/** "Use PIN", "Use pattern" or "Use password". */
@Composable
private fun credentialLabel(): String {
    val context = LocalContext.current
    val type = remember { context.appLockRepository().getLockType() }
    return stringResource(
        when (type) {
            PreferencesRepository.LOCK_TYPE_PATTERN -> R.string.use_pattern_button
            PreferencesRepository.LOCK_TYPE_PASSWORD -> R.string.use_password_button
            else -> R.string.use_pin_button
        }
    )
}
