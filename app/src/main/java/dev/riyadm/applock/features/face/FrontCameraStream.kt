package dev.riyadm.applock.features.face

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.hardware.display.DisplayManager
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.core.content.getSystemService
import java.util.concurrent.Executor
import kotlin.math.abs

/**
 * Upright pictures from the front camera, one after the other, on a thread of its own. Pictures
 * that come while the last one is still being looked at are dropped, so [onFrame] always gets a
 * fresh one. Nothing is stored.
 */
internal class FrontCameraStream(
    context: Context,
    private val onFrame: (RgbFrame) -> Unit,
    /** The camera can't be used (any more). Called at most once, on the stream's thread. */
    private val onError: () -> Unit,
) {
    private val context = context.applicationContext
    private val thread = HandlerThread("FaceCamera").apply { start() }
    private val handler = Handler(thread.looper)

    // Everything below belongs to the handler thread, except [closed].
    private var reader: ImageReader? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var openPending = false
    private var failed = false
    private var pixels = ByteArray(0)
    private var planes = Array(3) { ByteArray(0) }

    @Volatile
    private var closed = false

    fun start(prepare: () -> Unit) {
        handler.post {
            if (closed) return@post
            try {
                open()
                // While the camera is starting.
                prepare()
            } catch (e: Throwable) {
                // Also an UnsatisfiedLinkError, on a processor the networks can't run on.
                fail("Could not start", e)
            }
        }
    }

    fun stop() {
        if (closed) return
        closed = true
        handler.post(::release)
    }

    /** [block] on the stream's thread, after the last picture. */
    fun afterStop(block: () -> Unit) {
        handler.post {
            block()
            // Opened after all, the camera still has to be closed here.
            if (openPending) handler.postDelayed(thread::quitSafely, OPEN_GRACE_MS) else thread.quitSafely()
        }
    }

    @SuppressLint("MissingPermission")
    private fun open() {
        val manager = context.getSystemService<CameraManager>() ?: throw IllegalStateException("No camera service")
        val id = frontCameraId(manager) ?: throw IllegalStateException("No front camera")
        val characteristics = manager.getCameraCharacteristics(id)
        val size = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888)
            ?.minByOrNull { abs(it.width - WANTED.width) + abs(it.height - WANTED.height) }
            ?: throw IllegalStateException("No usable picture size")
        val sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270

        reader = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ source ->
                if (closed) return@setOnImageAvailableListener
                try {
                    val frame = source.acquireLatestImage()?.use { image ->
                        upright(image, (sensorOrientation + displayRotation()) % 360)
                    }
                    if (frame != null) onFrame(frame)
                } catch (e: Throwable) {
                    if (!closed) fail("Could not read a picture", e)
                }
            }, handler)
        }
        openPending = true
        try {
            manager.openCamera(id, deviceCallback(characteristics), handler)
        } catch (e: Exception) {
            openPending = false
            throw e
        }
    }

    private fun deviceCallback(characteristics: CameraCharacteristics) = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            openPending = false
            device = camera
            if (closed) release() else startSession(camera, characteristics)
        }

        override fun onDisconnected(camera: CameraDevice) {
            openPending = false
            device = camera
            fail("Camera taken by another app", null)
        }

        override fun onError(camera: CameraDevice, error: Int) {
            openPending = false
            device = camera
            fail("Camera error $error", null)
        }
    }

    private fun startSession(camera: CameraDevice, characteristics: CameraCharacteristics) {
        val surface = reader?.surface ?: return
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(captureSession: CameraCaptureSession) {
                if (closed) return
                session = captureSession
                try {
                    captureSession.setRepeatingRequest(request(camera, surface, characteristics), null, handler)
                } catch (e: Exception) {
                    fail("Could not start the pictures", e)
                }
            }

            override fun onConfigureFailed(captureSession: CameraCaptureSession) = fail("Session refused", null)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                camera.createCaptureSession(
                    SessionConfiguration(
                        SessionConfiguration.SESSION_REGULAR,
                        listOf(OutputConfiguration(surface)),
                        Executor { handler.post(it) },
                        callback
                    )
                )
            } else {
                @Suppress("DEPRECATION")
                camera.createCaptureSession(listOf(surface), callback, handler)
            }
        } catch (e: Exception) {
            fail("Could not create a session", e)
        }
    }

    private fun request(camera: CameraDevice, surface: Surface, characteristics: CameraCharacteristics): CaptureRequest =
        camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
            val focusModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            if (focusModes?.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }
            chooseFrameRate(characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES))
                ?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
        }.build()

    private fun displayRotation(): Int =
        when (context.getSystemService<DisplayManager>()?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

    /** Converts to RGB and turns by [rotation] degrees clockwise. */
    private fun upright(image: Image, rotation: Int): RgbFrame {
        val width = image.width
        val height = image.height
        val strides = IntArray(3)
        val steps = IntArray(3)
        for (i in 0..2) {
            val plane = image.planes[i]
            val buffer = plane.buffer.duplicate()
            if (planes[i].size < buffer.remaining()) planes[i] = ByteArray(buffer.remaining())
            buffer.get(planes[i], 0, buffer.remaining())
            strides[i] = plane.rowStride
            steps[i] = plane.pixelStride
        }
        if (pixels.size != width * height * 3) pixels = ByteArray(width * height * 3)
        val (lumas, blues, reds) = planes
        val out = pixels
        val turned = rotation == 90 || rotation == 270
        val outWidth = if (turned) height else width
        for (y in 0 until height) {
            for (x in 0 until width) {
                val luma = lumas[y * strides[0] + x * steps[0]].toInt() and 0xff
                val u = (blues[(y shr 1) * strides[1] + (x shr 1) * steps[1]].toInt() and 0xff) - 128
                val v = (reds[(y shr 1) * strides[2] + (x shr 1) * steps[2]].toInt() and 0xff) - 128
                val target = 3 * when (rotation) {
                    90 -> x * outWidth + (height - 1 - y)
                    180 -> (height - 1 - y) * outWidth + (width - 1 - x)
                    270 -> (width - 1 - x) * outWidth + y
                    else -> y * outWidth + x
                }
                out[target] = clamp(luma + ((359 * v) shr 8))
                out[target + 1] = clamp(luma - ((88 * u + 183 * v) shr 8))
                out[target + 2] = clamp(luma + ((454 * u) shr 8))
            }
        }
        return RgbFrame(outWidth, if (turned) width else height, out)
    }

    private fun clamp(value: Int): Byte = value.coerceIn(0, 255).toByte()

    private fun fail(message: String, error: Throwable?) {
        Log.w(TAG, "$message${error?.let { ": $it" }.orEmpty()}")
        release()
        if (failed || closed) return
        failed = true
        onError()
    }

    private fun release() {
        try {
            session?.close()
        } catch (_: Exception) {
        }
        session = null
        try {
            device?.close()
        } catch (_: Exception) {
        }
        device = null
        reader?.close()
        reader = null
    }

    companion object {
        private const val TAG = "FaceCamera"
        private const val OPEN_GRACE_MS = 10_000L
        private val WANTED = Size(640, 480)

        fun frontCameraId(manager: CameraManager): String? = try {
            manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) ==
                    CameraMetadata.LENS_FACING_FRONT
            }
        } catch (e: Exception) {
            Log.w(TAG, "Camera list unavailable: $e")
            null
        }

        /**
         * A blink takes a fifth of a second, so pictures have to come quickly even in dim light:
         * up to 30 a second, and of those ranges the one with the highest lower end up to 15,
         * which still leaves time for a bright picture.
         */
        internal fun chooseFrameRate(ranges: Array<Range<Int>>?): Range<Int>? =
            ranges?.filter { it.upper in 15..30 }
                ?.maxWithOrNull(compareBy({ minOf(it.lower, 15) }, { it.upper }, { -it.lower }))
    }
}
