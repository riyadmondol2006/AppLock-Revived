package dev.riyadm.applock.features.face

import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

/** An upright picture, three bytes (red, green, blue) per pixel. */
internal class RgbFrame(val width: Int, val height: Int, val rgb: ByteArray) {

    /** Average brightness, 0..255, of the square around ([cx], [cy]) with half side [half]. */
    fun brightness(cx: Float, cy: Float, half: Float): Float {
        val left = (cx - half).toInt().coerceIn(0, width - 1)
        val right = (cx + half).toInt().coerceIn(0, width - 1)
        val top = (cy - half).toInt().coerceIn(0, height - 1)
        val bottom = (cy + half).toInt().coerceIn(0, height - 1)
        var sum = 0L
        var count = 0
        for (y in top..bottom step SAMPLE_STEP) {
            for (x in left..right step SAMPLE_STEP) {
                // Green alone is close enough to how bright a pixel looks.
                sum += rgb[(y * width + x) * 3 + 1].toInt() and 0xff
                count++
            }
        }
        return if (count == 0) 0f else sum.toFloat() / count
    }

    /**
     * Fills [out] with a [size] x [size] picture as floats: `(value - offset) * scale` for each
     * colour. [map] says which point of this frame belongs to each pixel; points outside are black.
     */
    fun sampleInto(out: ByteBuffer, size: Int, map: AffineMap, offset: Float, scale: Float, mirrored: Boolean = false) {
        for (row in 0 until size) {
            val v = row + 0.5f
            for (column in 0 until size) {
                val u = if (mirrored) size - 1 - column + 0.5f else column + 0.5f
                val x = map.x(u, v) - 0.5f
                val y = map.y(u, v) - 0.5f
                val x0 = floor(x).toInt()
                val y0 = floor(y).toInt()
                val fx = x - x0
                val fy = y - y0
                for (channel in 0..2) {
                    val top = value(x0, y0, channel) * (1 - fx) + value(x0 + 1, y0, channel) * fx
                    val bottom = value(x0, y0 + 1, channel) * (1 - fx) + value(x0 + 1, y0 + 1, channel) * fx
                    out.putFloat((top * (1 - fy) + bottom * fy - offset) * scale)
                }
            }
        }
    }

    private fun value(x: Int, y: Int, channel: Int): Float =
        if (x < 0 || y < 0 || x >= width || y >= height) 0f
        else (rgb[(y * width + x) * 3 + channel].toInt() and 0xff).toFloat()

    private companion object {
        const val SAMPLE_STEP = 4
    }
}

internal data class Point(val x: Float, val y: Float) {
    fun distanceTo(other: Point): Float = hypot(x - other.x, y - other.y)
}

/** Maps a point (u, v) to (a·u + b·v + c, d·u + e·v + f). */
internal class AffineMap(
    private val a: Float, private val b: Float, private val c: Float,
    private val d: Float, private val e: Float, private val f: Float
) {
    fun x(u: Float, v: Float): Float = a * u + b * v + c
    fun y(u: Float, v: Float): Float = d * u + e * v + f

    companion object {
        /** A whole frame, fitted into a [size] x [size] square with black bars. */
        fun letterbox(width: Int, height: Int, size: Int): AffineMap {
            val side = max(width, height).toFloat()
            val scale = side / size
            return AffineMap(scale, 0f, (width - side) / 2, 0f, scale, (height - side) / 2)
        }

        /** A square of [side] around [center], turned by ([cos], [sin]), as a [size] x [size] picture. */
        fun rotatedSquare(center: Point, side: Float, cos: Float, sin: Float, size: Int): AffineMap {
            val c = cos * side / size
            val s = sin * side / size
            val half = size / 2f
            return AffineMap(c, -s, center.x - half * c + half * s, s, c, center.y - half * s - half * c)
        }

        /**
         * The best fit (moving, turning and scaling only) that takes [from] to [to]. Both hold
         * the same points in the same order.
         */
        fun fit(from: List<Point>, to: List<Point>): AffineMap {
            val fromX = from.map { it.x }.average().toFloat()
            val fromY = from.map { it.y }.average().toFloat()
            val toX = to.map { it.x }.average().toFloat()
            val toY = to.map { it.y }.average().toFloat()
            var norm = 0f
            var along = 0f
            var across = 0f
            for (i in from.indices) {
                val px = from[i].x - fromX
                val py = from[i].y - fromY
                val qx = to[i].x - toX
                val qy = to[i].y - toY
                norm += px * px + py * py
                along += px * qx + py * qy
                across += px * qy - py * qx
            }
            val c = along / norm
            val s = across / norm
            return AffineMap(c, -s, toX - c * fromX + s * fromY, s, c, toY - s * fromX - c * fromY)
        }
    }
}
