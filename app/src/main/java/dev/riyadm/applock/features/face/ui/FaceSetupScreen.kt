package dev.riyadm.applock.features.face.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.PhonelinkLock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.navigation.NavController
import dev.riyadm.applock.R
import dev.riyadm.applock.core.utils.openAppInfoSettings
import dev.riyadm.applock.features.face.FaceEnrollment
import dev.riyadm.applock.features.face.FaceReading
import dev.riyadm.applock.features.face.FaceScan
import dev.riyadm.applock.features.face.FaceTemplate
import dev.riyadm.applock.features.face.FaceTemplateStore
import dev.riyadm.applock.features.face.FaceUnlock
import dev.riyadm.applock.ui.components.ExpressiveShapeIcon
import dev.riyadm.applock.ui.components.SecureWindowEffect
import dev.riyadm.applock.ui.motion.rememberAppHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SetupPage { INTRO, SCAN, TRY, SAVE_FAILED, NO_CAMERA }

/**
 * Sets up the face check: explains it, looks at the face, and lets the user try it once. Only then
 * is the face saved and the check turned on, so nobody ends up with one that doesn't know them.
 */
@Composable
fun FaceSetupScreen(navController: NavController) {
    val context = LocalContext.current
    val faceUnlock = remember { FaceUnlock(context) }
    val scope = rememberCoroutineScope()
    // Saved: App Lock's own lock comes up after the camera permission dialog, and the setup goes on
    // where it was once that is open.
    var page by rememberSaveable { mutableStateOf(SetupPage.INTRO) }
    var template by remember { mutableStateOf<FaceTemplate?>(null) }
    var cameraDenied by remember { mutableStateOf(false) }
    val leave = dropUnlessResumed { navController.popBackStack() }

    SecureWindowEffect()

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraDenied = !granted
        if (granted) page = SetupPage.SCAN
    }

    fun start() {
        template = null
        if (faceUnlock.hasCameraPermission) page = SetupPage.SCAN
        else permission.launch(android.Manifest.permission.CAMERA)
    }

    BackHandler(enabled = page != SetupPage.INTRO) { page = SetupPage.INTRO }

    // The face that was looked at is only in memory, and the camera can be taken away meanwhile.
    val shown = when {
        page == SetupPage.TRY && template == null -> SetupPage.SCAN
        else -> page
    }
    when (if (shown == SetupPage.SCAN && !faceUnlock.hasCameraPermission) SetupPage.INTRO else shown) {
        SetupPage.INTRO -> FaceIntroPage(
            cameraDenied = cameraDenied,
            onStart = ::start,
            onOpenSettings = { openAppInfoSettings(context) },
            onBack = leave
        )

        SetupPage.SCAN -> FaceScanPage(
            onDone = {
                template = it
                page = SetupPage.TRY
            },
            onUnavailable = { page = SetupPage.NO_CAMERA },
            onCancel = { page = SetupPage.INTRO }
        )

        SetupPage.TRY -> FaceCheckScreen(
            appName = null,
            title = stringResource(R.string.face_setup_try),
            fallbackAlways = true,
            fallbackLabel = stringResource(R.string.face_setup_restart),
            template = template,
            staysOpen = true,
            onPassed = {
                val result = template
                scope.launch {
                    val saved = result != null && withContext(Dispatchers.IO) {
                        FaceTemplateStore(context).save(result)
                    }
                    if (saved) {
                        faceUnlock.isEnabled = true
                        navController.popBackStack()
                    } else {
                        page = SetupPage.SAVE_FAILED
                    }
                }
            },
            onFallback = { start() }
        )

        SetupPage.SAVE_FAILED -> FaceMessagePage(
            text = stringResource(R.string.face_setup_save_failed),
            onRetry = ::start,
            onBack = { page = SetupPage.INTRO }
        )

        SetupPage.NO_CAMERA -> FaceMessagePage(
            text = stringResource(R.string.face_check_unavailable),
            onRetry = ::start,
            onBack = { page = SetupPage.INTRO }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FaceIntroPage(cameraDenied: Boolean, onStart: () -> Unit, onOpenSettings: () -> Unit, onBack: () -> Unit) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = {
                    IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes()) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.settings_screen_back_cd)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ExpressiveShapeIcon(icon = Icons.Rounded.Face, size = 96.dp)
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.face_title),
                style = MaterialTheme.typography.headlineMediumEmphasized,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.face_setup_text),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                FacePoint(Icons.Rounded.Bedtime, stringResource(R.string.face_setup_point_awake))
                FacePoint(Icons.Rounded.Dialpad, stringResource(R.string.face_setup_point_fallback))
                FacePoint(Icons.Rounded.PhonelinkLock, stringResource(R.string.face_setup_point_private))
            }
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.face_setup_limits),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (cameraDenied) {
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.face_setup_camera_denied),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center
                )
                TextButton(onClick = onOpenSettings, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.trusted_action_open_settings))
                }
            }
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onStart,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ButtonDefaults.MediumContainerHeight)
            ) { Text(stringResource(R.string.face_setup_start)) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun FacePoint(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

private class ScanState(
    val step: FaceEnrollment.Step,
    val hint: FaceEnrollment.Hint,
    val progress: Float,
    val template: FaceTemplate?
)

private class EnrollmentReader : FaceScan.Reader<ScanState> {
    private val enrollment = FaceEnrollment()

    override fun prepare() = Unit

    override fun wantsIdentity(reading: FaceReading, now: Long) = enrollment.wantsIdentity(reading)

    override fun onPicture(reading: FaceReading?, now: Long): ScanState {
        enrollment.onPicture(reading, now)
        return ScanState(enrollment.step, enrollment.hint, enrollment.progress, enrollment.template)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FaceScanPage(onDone: (FaceTemplate) -> Unit, onUnavailable: () -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val haptics = rememberAppHaptics()
    var step by remember { mutableStateOf(FaceEnrollment.Step.FRONT) }
    var hint by remember { mutableStateOf(FaceEnrollment.Hint.NONE) }
    var progress by remember { mutableFloatStateOf(0f) }
    var picture by remember { mutableStateOf<ImageBitmap?>(null) }
    val done by rememberUpdatedState(onDone)
    val gone by rememberUpdatedState(onUnavailable)

    LifecycleResumeEffect(Unit) {
        var finished = false
        lateinit var scan: FaceScan<ScanState>
        scan = FaceScan(
            context, EnrollmentReader(),
            onUpdate = { state, bitmap ->
                if (!finished) {
                    picture = bitmap.asImageBitmap()
                    // Felt with closed eyes too: that is how the last step says it is over.
                    if (state.step != step) haptics.confirm()
                    step = state.step
                    hint = state.hint
                    progress = state.progress
                    state.template?.let {
                        finished = true
                        scan.stop()
                        done(it)
                    }
                }
            },
            onUnavailable = {
                scan.stop()
                gone()
            }
        )
        scan.start()
        onPauseOrDispose { scan.stop() }
    }

    FaceScreenLayout(
        fillLight = hint == FaceEnrollment.Hint.TOO_DARK,
        viewfinder = { size ->
            FaceViewfinder(picture, MaterialTheme.colorScheme.primary, progress, size)
        }
    ) {
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(R.string.face_setup_step, step.ordinal.coerceAtMost(3) + 1, 4),
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(
                when (step) {
                    FaceEnrollment.Step.FRONT -> R.string.face_setup_front
                    FaceEnrollment.Step.ONE_SIDE -> R.string.face_setup_side
                    FaceEnrollment.Step.OTHER_SIDE -> R.string.face_setup_other_side
                    FaceEnrollment.Step.CLOSE_EYES, FaceEnrollment.Step.DONE -> R.string.face_setup_close_eyes
                }
            ),
            style = MaterialTheme.typography.titleLargeEmphasized,
            textAlign = TextAlign.Center,
            // Room for two lines, so that the picture stays where it is from step to step.
            minLines = 2,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
        )
        Spacer(Modifier.height(8.dp))
        Text(
            hint.message?.let { stringResource(it) }.orEmpty(),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            minLines = 2
        )
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onCancel, shapes = ButtonDefaults.shapes()) {
            Text(stringResource(R.string.cancel_button))
        }
    }
}

private val FaceEnrollment.Hint.message: Int?
    get() = when (this) {
        FaceEnrollment.Hint.NONE -> null
        FaceEnrollment.Hint.NO_FACE -> R.string.face_hint_no_face
        FaceEnrollment.Hint.TOO_FAR -> R.string.face_hint_closer
        FaceEnrollment.Hint.TOO_DARK -> R.string.face_hint_dark
        FaceEnrollment.Hint.LOOK_STRAIGHT -> R.string.face_hint_straight
        FaceEnrollment.Hint.TURN_LESS -> R.string.face_hint_turn_less
        FaceEnrollment.Hint.OPEN_EYES -> R.string.face_hint_open_eyes
        FaceEnrollment.Hint.OTHER_PERSON -> R.string.face_hint_other_person
        FaceEnrollment.Hint.EYES_UNCLEAR -> R.string.face_hint_eyes_unclear
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FaceMessagePage(text: String, onRetry: () -> Unit, onBack: () -> Unit) {
    FaceScreenLayout(
        fillLight = false,
        viewfinder = { size -> FaceViewfinder(null, MaterialTheme.colorScheme.error, null, size) }
    ) {
        Spacer(Modifier.height(24.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(24.dp))
        Button(onClick = onRetry, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.face_check_again)) }
        TextButton(onClick = onBack, shapes = ButtonDefaults.shapes()) { Text(stringResource(R.string.cancel_button)) }
    }
}
