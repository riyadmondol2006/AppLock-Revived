package dev.riyadm.applock.features.face

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/**
 * Runs the front camera and the networks and feeds what they see to [reader], for as long as it
 * is started. Create a new one for every look.
 */
internal class FaceScan<T : Any>(
    context: Context,
    private val reader: Reader<T>,
    /** Main thread: what the last picture led to, and a small mirrored picture to show. */
    private val onUpdate: (T, Bitmap) -> Unit,
    /** Main thread: no camera, or this phone can't run the networks. */
    private val onUnavailable: () -> Unit,
) {
    /** Called on the camera's thread only. */
    interface Reader<T : Any> {
        /** Before the first picture. An exception counts as "unavailable". */
        fun prepare()
        fun wantsIdentity(reading: FaceReading, now: Long): Boolean
        fun onPicture(reading: FaceReading?, now: Long): T
    }

    private val context = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var models: FaceModels? = null
    private var pictures = 0
    private var startedAt = 0L

    @Volatile
    private var stopped = false

    private val camera = FrontCameraStream(context, ::onFrame) {
        mainHandler.post { if (!stopped) onUnavailable() }
    }

    fun start() {
        startedAt = SystemClock.elapsedRealtime()
        camera.start {
            reader.prepare()
            models = FaceModels(context)
            Log.d(TAG, "Networks ready after ${SystemClock.elapsedRealtime() - startedAt} ms")
        }
    }

    fun stop() {
        if (stopped) return
        stopped = true
        camera.stop()
        camera.afterStop {
            models?.close()
            models = null
            Log.d(TAG, "$pictures pictures in ${SystemClock.elapsedRealtime() - startedAt} ms")
        }
    }

    private fun onFrame(frame: RgbFrame) {
        val networks = models ?: return
        val now = SystemClock.elapsedRealtime()
        pictures++
        val face = networks.find(frame)
        val reading = face?.let {
            val identity = if (reader.wantsIdentity(it.reading, now)) networks.identify(frame, it) else null
            it.reading.withIdentity(identity)
        }
        val result = reader.onPicture(reading, now)
        val preview = preview(frame)
        mainHandler.post { if (!stopped) onUpdate(result, preview) }
    }

    /** The middle square, mirrored like a mirror does. */
    private fun preview(frame: RgbFrame): Bitmap {
        val side = minOf(frame.width, frame.height)
        val left = (frame.width - side) / 2
        val top = (frame.height - side) / 2
        val colors = IntArray(PREVIEW_SIZE * PREVIEW_SIZE)
        for (y in 0 until PREVIEW_SIZE) {
            val sourceY = top + y * side / PREVIEW_SIZE
            for (x in 0 until PREVIEW_SIZE) {
                val i = (sourceY * frame.width + left + side - 1 - x * side / PREVIEW_SIZE) * 3
                colors[y * PREVIEW_SIZE + x] = (0xff shl 24) or
                    ((frame.rgb[i].toInt() and 0xff) shl 16) or
                    ((frame.rgb[i + 1].toInt() and 0xff) shl 8) or
                    (frame.rgb[i + 2].toInt() and 0xff)
            }
        }
        return Bitmap.createBitmap(colors, PREVIEW_SIZE, PREVIEW_SIZE, Bitmap.Config.ARGB_8888)
    }

    private companion object {
        const val TAG = "FaceScan"
        const val PREVIEW_SIZE = 320
    }
}
