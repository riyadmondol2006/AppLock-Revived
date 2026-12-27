package dev.riyadm.applock.features.face

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * What App Lock remembers of the owner's face: a few vectors that only say how alike two faces
 * are (no picture can be made from them that shows the face), and how far each eye is open when
 * it is open and when it is closed.
 */
internal class FaceTemplate(
    val identities: List<FloatArray>,
    val leftOpen: Float,
    val rightOpen: Float,
    val leftClosed: Float,
    val rightClosed: Float,
) {
    /** How alike [identity] is to the closest saved view, -1..1. */
    fun match(identity: FloatArray): Float = identities.maxOfOrNull { similarity(it, identity) } ?: -1f

    /** Both eyes clearly open for this person; one lifted eyelid isn't enough. */
    fun eyesOpen(reading: FaceReading): Boolean =
        reading.leftEye >= level(leftClosed, leftOpen, OPEN_AT) &&
            reading.rightEye >= level(rightClosed, rightOpen, OPEN_AT)

    fun eyesClosed(reading: FaceReading): Boolean =
        reading.leftEye <= level(leftClosed, leftOpen, CLOSED_AT) &&
            reading.rightEye <= level(rightClosed, rightOpen, CLOSED_AT)

    fun toBytes(): ByteArray = ByteArrayOutputStream().also { bytes ->
        DataOutputStream(bytes).use { out ->
            out.writeInt(FORMAT)
            listOf(leftOpen, rightOpen, leftClosed, rightClosed).forEach(out::writeFloat)
            out.writeInt(identities.size)
            out.writeInt(identities.first().size)
            identities.forEach { vector -> vector.forEach(out::writeFloat) }
        }
    }.toByteArray()

    companion object {
        private const val FORMAT = 1
        private const val OPEN_AT = 0.5f
        private const val CLOSED_AT = 0.42f

        private fun level(closed: Float, open: Float, part: Float) = closed + (open - closed) * part

        /** Null for anything that isn't a complete template. */
        fun fromBytes(bytes: ByteArray): FaceTemplate? = try {
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                if (input.readInt() != FORMAT) return null
                val eyes = List(4) { input.readFloat() }
                val count = input.readInt()
                val length = input.readInt()
                if (count !in 1..16 || length !in 1..1024) return null
                val identities = List(count) { FloatArray(length) { input.readFloat() } }
                if (input.read() != -1) return null
                val usable = identities.all { it.normalized() != null } && eyes.all { it.isFinite() } &&
                    eyes[0] > eyes[2] && eyes[1] > eyes[3]
                if (usable) FaceTemplate(identities, eyes[0], eyes[1], eyes[2], eyes[3]) else null
            }
        } catch (_: java.io.IOException) {
            null
        }
    }
}
