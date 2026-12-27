package dev.riyadm.applock.features.face

import android.content.Context
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The three neural networks that read a face, run on this device's processor: one finds the face,
 * one places 478 points on it (the eyelids among them), and one says who it is. Loading them
 * takes a moment. Use from one thread at a time.
 */
internal class FaceModels(context: Context) : Closeable {

    /** Where the face and its points are in a frame, in pixels. */
    class Face(val reading: FaceReading, private val points: FloatArray) {
        fun point(index: Int) = Point(points[index * 2], points[index * 2 + 1])
    }

    private val options = Interpreter.Options().setNumThreads(2)
    private val detector = Interpreter(context.model("detector"), options)
    private val landmarks = Interpreter(context.model("landmarks"), options)
    private val recognition = Interpreter(context.model("recognition"), options)

    private val detectorInput = floats(DETECTOR_SIZE * DETECTOR_SIZE * 3)
    private val landmarksInput = floats(LANDMARKS_SIZE * LANDMARKS_SIZE * 3)
    private val recognitionInput = floats(2 * FACE_SIZE * FACE_SIZE * 3)

    private val boxes = Array(1) { Array(ANCHORS) { FloatArray(BOX_VALUES) } }
    private val boxScores = Array(1) { Array(ANCHORS) { FloatArray(1) } }
    private val meshOut = floats(LANDMARKS * 3)
    private val presenceOut = floats(1)
    private val identityOut = Array(2) { FloatArray(IDENTITY_SIZE) }

    private val boxesIndex = detector.outputIndex("regressors")
    private val scoresIndex = detector.outputIndex("classificators")
    private val meshIndex = landmarks.outputIndex("Identity")
    private val presenceIndex = landmarks.outputIndex("Identity_1")

    /** The clearest face in [frame], or null. */
    fun find(frame: RgbFrame): Face? {
        detectorInput.rewind()
        val toFrame = AffineMap.letterbox(frame.width, frame.height, DETECTOR_SIZE)
        frame.sampleInto(detectorInput, DETECTOR_SIZE, toFrame, offset = 127.5f, scale = 1 / 127.5f)
        detectorInput.rewind()
        detector.runForMultipleInputsOutputs(
            arrayOf<Any>(detectorInput),
            mapOf<Int, Any>(boxesIndex to boxes, scoresIndex to boxScores)
        )
        val scores = boxScores[0]
        var best = 0
        for (i in 1 until ANCHORS) if (scores[i][0] > scores[best][0]) best = i
        if (sigmoid(scores[best][0]) < MIN_FACE_SCORE) return null

        val box = boxes[0][best]
        val anchorX = anchorX(best) * DETECTOR_SIZE
        val anchorY = anchorY(best) * DETECTOR_SIZE
        fun at(x: Float, y: Float) = Point(toFrame.x(x + anchorX, y + anchorY), toFrame.y(x + anchorX, y + anchorY))
        val center = at(box[0], box[1])
        val scale = max(frame.width, frame.height).toFloat() / DETECTOR_SIZE
        val size = max(box[2], box[3]) * scale
        val eyeA = at(box[4], box[5])
        val eyeB = at(box[6], box[7])
        if (size <= 0f) return null

        // Turned so that the eyes are level, with some room around the face.
        val angle = atan2(eyeB.y - eyeA.y, eyeB.x - eyeA.x)
        val crop = AffineMap.rotatedSquare(center, size * CROP, cos(angle), sin(angle), LANDMARKS_SIZE)
        landmarksInput.rewind()
        frame.sampleInto(landmarksInput, LANDMARKS_SIZE, crop, offset = 0f, scale = 1 / 255f)
        landmarksInput.rewind()
        meshOut.rewind()
        presenceOut.rewind()
        landmarks.runForMultipleInputsOutputs(
            arrayOf<Any>(landmarksInput),
            mapOf<Int, Any>(meshIndex to meshOut, presenceIndex to presenceOut)
        )
        val points = FloatArray(LANDMARKS * 2)
        for (i in 0 until LANDMARKS) {
            val u = meshOut.getFloat(i * 12)
            val v = meshOut.getFloat(i * 12 + 4)
            points[i * 2] = crop.x(u, v)
            points[i * 2 + 1] = crop.y(u, v)
        }
        return Face(
            read(frame, center, size, presenceOut.getFloat(0), points),
            points
        )
    }

    private fun read(frame: RgbFrame, center: Point, size: Float, presence: Float, points: FloatArray): FaceReading {
        fun p(index: Int) = Point(points[index * 2], points[index * 2 + 1])
        val outerLeft = p(LEFT_EYE[0])
        val outerRight = p(RIGHT_EYE[3])
        val eyeDistance = outerLeft.distanceTo(outerRight).coerceAtLeast(1f)
        val nose = p(NOSE)
        val along = ((nose.x - (outerLeft.x + outerRight.x) / 2) * (outerRight.x - outerLeft.x) +
            (nose.y - (outerLeft.y + outerRight.y) / 2) * (outerRight.y - outerLeft.y)) / eyeDistance
        val width = min(frame.width, frame.height).toFloat()
        return FaceReading(
            centerX = center.x / width,
            centerY = center.y / width,
            size = size / width,
            presence = presence,
            yaw = along / eyeDistance,
            leftEye = opening(LEFT_EYE, ::p),
            rightEye = opening(RIGHT_EYE, ::p),
            brightness = frame.brightness(center.x, center.y, size * 0.4f)
        )
    }

    private inline fun opening(eye: IntArray, p: (Int) -> Point): Float {
        val width = p(eye[0]).distanceTo(p(eye[3])).coerceAtLeast(1f)
        return (p(eye[1]).distanceTo(p(eye[5])) + p(eye[2]).distanceTo(p(eye[4]))) / (2 * width)
    }

    /** Who [face] is: a vector of length 1, or null if the network returned nothing usable. */
    fun identify(frame: RgbFrame, face: Face): FloatArray? {
        val map = AffineMap.fit(FACE_POINTS, FACE_LANDMARKS.map(face::point))
        recognitionInput.rewind()
        // The face and its mirror image: the sum of both is steadier.
        frame.sampleInto(recognitionInput, FACE_SIZE, map, offset = 127.5f, scale = 1 / 128f)
        frame.sampleInto(recognitionInput, FACE_SIZE, map, offset = 127.5f, scale = 1 / 128f, mirrored = true)
        recognitionInput.rewind()
        recognition.run(recognitionInput, identityOut)
        return FloatArray(IDENTITY_SIZE) { identityOut[0][it] + identityOut[1][it] }.normalized()
    }

    override fun close() {
        detector.close()
        landmarks.close()
        recognition.close()
    }

    private companion object {
        const val DETECTOR_SIZE = 128
        const val LANDMARKS_SIZE = 256
        const val FACE_SIZE = 112
        const val IDENTITY_SIZE = 192
        const val BOX_VALUES = 16
        const val LANDMARKS = 478
        const val MIN_FACE_SCORE = 0.5f
        const val CROP = 1.5f

        /** Outer corner, two points above, inner corner, two points below. */
        val LEFT_EYE = intArrayOf(33, 160, 158, 133, 153, 144)
        val RIGHT_EYE = intArrayOf(362, 385, 387, 263, 373, 380)
        const val NOSE = 1

        /** Both pupils, the nose tip and the corners of the mouth, and where the network wants them. */
        val FACE_LANDMARKS = listOf(468, 473, 1, 61, 291)
        val FACE_POINTS = listOf(
            Point(38.2946f, 51.6963f), Point(73.5318f, 51.5014f), Point(56.0252f, 71.7366f),
            Point(41.5493f, 92.3655f), Point(70.7299f, 92.2041f)
        )

        // The detector looks at a 16x16 grid with 2 boxes each, then at an 8x8 grid with 6 each.
        const val FINE_GRID = 16
        const val FINE_BOXES = FINE_GRID * FINE_GRID * 2
        const val COARSE_GRID = 8
        const val ANCHORS = FINE_BOXES + COARSE_GRID * COARSE_GRID * 6

        fun anchorX(i: Int): Float =
            if (i < FINE_BOXES) (i / 2 % FINE_GRID + 0.5f) / FINE_GRID
            else ((i - FINE_BOXES) / 6 % COARSE_GRID + 0.5f) / COARSE_GRID

        fun anchorY(i: Int): Float =
            if (i < FINE_BOXES) (i / 2 / FINE_GRID + 0.5f) / FINE_GRID
            else ((i - FINE_BOXES) / 6 / COARSE_GRID + 0.5f) / COARSE_GRID

        fun sigmoid(x: Float): Float = 1 / (1 + exp(-x.coerceIn(-80f, 80f)))

        fun floats(count: Int): ByteBuffer = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())

        fun Interpreter.outputIndex(name: String): Int =
            (0 until outputTensorCount).first { getOutputTensor(it).name() == name }

        /** Mapped from the APK, where these files are stored uncompressed. */
        fun Context.model(name: String): MappedByteBuffer = assets.openFd("face/$name.tflite").use { fd ->
            FileInputStream(fd.fileDescriptor).use { input ->
                input.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
    }
}
