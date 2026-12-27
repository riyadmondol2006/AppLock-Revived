package dev.riyadm.applock.features.face

import java.io.File
import kotlin.math.sqrt

/**
 * Recorded readings, one picture per line: time, centre x and y, size, presence, yaw, left and
 * right eye, brightness, likeness to the owner. A line with only a time had no face in it.
 */
internal class FaceTrace(private val rows: List<FloatArray>, private val times: List<Long>) {

    fun between(from: Int, to: Int) = FaceTrace(rows.subList(from, to), times.subList(from, to))

    /** The state of [check] after every picture, until it is final. */
    fun run(check: FaceCheck): List<FaceCheck.State> {
        val states = mutableListOf<FaceCheck.State>()
        for (i in rows.indices) {
            val plain = rows[i].takeIf { it.isNotEmpty() }?.let(::reading)
            val reading = plain?.let {
                if (check.wantsIdentity(it, times[i])) it.withIdentity(identityWith(rows[i][8])) else it
            }
            states += check.onPicture(reading, times[i])
            if (states.last().isFinal) break
        }
        return states
    }

    fun readings(): List<Pair<Long, FaceReading?>> = rows.indices.map { i ->
        times[i] to rows[i].takeIf { it.isNotEmpty() }?.let { reading(it).withIdentity(identityWith(it[8])) }
    }

    private fun reading(v: FloatArray) = FaceReading(
        centerX = v[0], centerY = v[1], size = v[2], presence = v[3], yaw = v[4],
        leftEye = v[5], rightEye = v[6], brightness = v[7]
    )

    val start: Long get() = times.first()

    companion object {
        fun parse(lines: List<String>): FaceTrace {
            val parts = lines.filter { it.isNotBlank() }.map { it.split(',') }
            return FaceTrace(
                rows = parts.map { row -> FloatArray(row.size - 1) { row[it + 1].toFloat() } },
                times = parts.map { it[0].toLong() }
            )
        }

        fun resource(name: String): FaceTrace =
            parse(FaceTrace::class.java.getResource("/face/$name.csv")!!.readText().lines())

        fun file(file: File): FaceTrace = parse(file.readLines())

        val OWNER = floatArrayOf(1f, 0f)

        /** A vector this alike to [OWNER]. */
        fun identityWith(likeness: Float) = floatArrayOf(likeness, sqrt(1 - likeness * likeness))
    }
}
