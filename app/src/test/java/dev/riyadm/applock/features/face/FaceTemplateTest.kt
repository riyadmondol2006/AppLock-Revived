package dev.riyadm.applock.features.face

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin

class FaceTemplateTest {

    private val template = FaceTemplate(
        listOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f)), 0.3f, 0.28f, 0.05f, 0.06f
    )

    @Test
    fun itSurvivesBeingSaved() {
        val copy = FaceTemplate.fromBytes(template.toBytes())!!
        assertThat(copy.identities.map { it.toList() }).isEqualTo(template.identities.map { it.toList() })
        assertThat(listOf(copy.leftOpen, copy.rightOpen, copy.leftClosed, copy.rightClosed))
            .containsExactly(0.3f, 0.28f, 0.05f, 0.06f).inOrder()
    }

    @Test
    fun damagedDataIsRefused() {
        val bytes = template.toBytes()
        assertThat(FaceTemplate.fromBytes(ByteArray(0))).isNull()
        assertThat(FaceTemplate.fromBytes(bytes.copyOf(bytes.size - 1))).isNull()
        assertThat(FaceTemplate.fromBytes(bytes + 0)).isNull()
        assertThat(FaceTemplate.fromBytes(ByteArray(bytes.size) { 0x7f })).isNull()
        // Eyes that are "open" and "closed" the same way would let closed ones pass.
        assertThat(
            FaceTemplate.fromBytes(FaceTemplate(template.identities, 0.1f, 0.1f, 0.1f, 0.1f).toBytes())
        ).isNull()
        // A vector of nothing is like nobody.
        assertThat(
            FaceTemplate.fromBytes(FaceTemplate(listOf(FloatArray(3)), 0.3f, 0.3f, 0f, 0f).toBytes())
        ).isNull()
    }

    @Test
    fun theClosestViewCounts() {
        assertThat(template.match(floatArrayOf(0f, 1f, 0f))).isEqualTo(1f)
        assertThat(template.match(floatArrayOf(0f, 0f, 1f))).isEqualTo(0f)
        assertThat(template.match(floatArrayOf(1f, 0f))).isEqualTo(-1f)
    }

    @Test
    fun fittingFindsMoveTurnAndScale() {
        val from = listOf(Point(10f, 10f), Point(50f, 12f), Point(30f, 60f), Point(12f, 80f))
        val c = 1.7f * cos(0.4f)
        val s = 1.7f * sin(0.4f)
        val to = from.map { Point(c * it.x - s * it.y + 5f, s * it.x + c * it.y - 9f) }
        val map = AffineMap.fit(from, to)
        from.zip(to).forEach { (a, b) ->
            assertThat(map.x(a.x, a.y)).isWithin(0.01f).of(b.x)
            assertThat(map.y(a.x, a.y)).isWithin(0.01f).of(b.y)
        }
    }

    @Test
    fun aTurnedSquareIsAroundItsCentre() {
        val map = AffineMap.rotatedSquare(Point(100f, 80f), 64f, cos(0.3f), sin(0.3f), 256)
        assertThat(map.x(128f, 128f)).isWithin(0.01f).of(100f)
        assertThat(map.y(128f, 128f)).isWithin(0.01f).of(80f)
        assertThat(Point(map.x(0f, 0f), map.y(0f, 0f)).distanceTo(Point(map.x(256f, 0f), map.y(256f, 0f))))
            .isWithin(0.01f).of(64f)
    }

    @Test
    fun picturesAreSampledAndMirrored() {
        // Two pixels: red and blue.
        val frame = RgbFrame(2, 1, byteArrayOf(-1, 0, 0, 0, 0, -1))
        val map = AffineMap(1f, 0f, 0f, 0f, 1f, 0f)
        fun sample(mirrored: Boolean): List<Float> {
            val out = ByteBuffer.allocate(2 * 2 * 3 * 4).order(ByteOrder.nativeOrder())
            frame.sampleInto(out, 2, map, offset = 0f, scale = 1 / 255f, mirrored = mirrored)
            out.rewind()
            return List(6) { out.getFloat() }
        }
        assertThat(sample(false)).containsExactly(1f, 0f, 0f, 0f, 0f, 1f).inOrder()
        assertThat(sample(true)).containsExactly(0f, 0f, 1f, 1f, 0f, 0f).inOrder()
    }
}
