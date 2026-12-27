package dev.riyadm.applock.features.face

import kotlin.math.sqrt

/**
 * What one camera picture says about the face in it. Distances are parts of the picture's width,
 * so they don't depend on the camera's resolution.
 */
internal class FaceReading(
    val centerX: Float,
    val centerY: Float,
    /** Side of the box around the face. */
    val size: Float,
    /** How sure the landmark model is that this is a face seen from the front; about 14 and up is. */
    val presence: Float,
    /** Nose tip against the middle of the eyes, in eye distances: 0 looks straight, below 0 to one side. */
    val yaw: Float,
    /** How far each eye is open: the height of the opening by its width, about 0.3 open and 0.05 closed. */
    val leftEye: Float,
    val rightEye: Float,
    /** 0..255 */
    val brightness: Float,
    /** Who this is, as a vector of length 1; only measured on request. */
    val identity: FloatArray? = null,
) {
    val eyes: Float get() = (leftEye + rightEye) / 2

    fun withIdentity(identity: FloatArray?): FaceReading =
        FaceReading(centerX, centerY, size, presence, yaw, leftEye, rightEye, brightness, identity)

    /** Another face than [previous], or the same one moved faster than a head does. */
    fun jumpedFrom(previous: FaceReading): Boolean {
        val dx = centerX - previous.centerX
        val dy = centerY - previous.centerY
        val ratio = size / previous.size
        return sqrt(dx * dx + dy * dy) > MAX_JUMP * previous.size || ratio !in 1 / MAX_GROWTH..MAX_GROWTH
    }

    /** Seen from the front, large and sharp enough to tell the eyes and the person. */
    val problem: Problem?
        get() = when {
            size < MIN_SIZE -> Problem.TOO_FAR
            brightness < MIN_BRIGHTNESS -> Problem.TOO_DARK
            presence < MIN_PRESENCE || yaw !in -MAX_YAW..MAX_YAW -> Problem.NOT_FRONTAL
            else -> null
        }

    enum class Problem { TOO_FAR, TOO_DARK, NOT_FRONTAL }

    companion object {
        const val MIN_SIZE = 0.22f
        const val MIN_BRIGHTNESS = 28f
        const val MIN_PRESENCE = 8f
        const val MAX_YAW = 0.3f
        private const val MAX_JUMP = 0.45f
        private const val MAX_GROWTH = 1.45f
    }
}

internal fun similarity(a: FloatArray, b: FloatArray): Float {
    if (a.size != b.size) return -1f
    var sum = 0f
    for (i in a.indices) sum += a[i] * b[i]
    return sum
}

/** Scaled to length 1, or null if there is nothing to scale. */
internal fun FloatArray.normalized(): FloatArray? {
    val length = sqrt(similarity(this, this))
    if (!length.isFinite() || length < 1e-6f) return null
    return FloatArray(size) { this[it] / length }
}

internal fun meanDirection(vectors: List<FloatArray>): FloatArray? {
    val first = vectors.firstOrNull() ?: return null
    return FloatArray(first.size) { i -> vectors.sumOf { it[i].toDouble() }.toFloat() }.normalized()
}

internal fun median(values: Collection<Float>): Float {
    val sorted = values.sorted()
    return if (sorted.isEmpty()) 0f else sorted[sorted.size / 2]
}
