package dev.riyadm.applock.features.face

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.features.face.FaceEnrollment.Hint
import dev.riyadm.applock.features.face.FaceEnrollment.Step
import org.junit.Test

class FaceEnrollmentTest {

    private val enrollment = FaceEnrollment()
    private var now = 0L

    private fun see(
        count: Int, eyes: Float = 0.3f, yaw: Float = 0f, likeness: Float = 0.95f, brightness: Float = 120f
    ) = repeat(count) {
        now += 50
        val reading = FaceReading(0.5f, 0.6f, 0.5f, 20f, yaw, eyes, eyes, brightness)
        enrollment.onPicture(
            if (enrollment.wantsIdentity(reading)) reading.withIdentity(FaceTrace.identityWith(likeness)) else reading,
            now
        )
    }

    private fun seeFrontAndSides() {
        see(10)
        see(5, yaw = -0.25f)
        see(5, yaw = 0.25f)
    }

    @Test
    fun allStepsMakeATemplateThatKnowsThePerson() {
        see(10)
        assertThat(enrollment.step).isEqualTo(Step.ONE_SIDE)
        see(5, yaw = -0.25f)
        assertThat(enrollment.step).isEqualTo(Step.OTHER_SIDE)
        see(5, yaw = 0.25f)
        assertThat(enrollment.step).isEqualTo(Step.CLOSE_EYES)
        see(30, eyes = 0.06f)
        assertThat(enrollment.step).isEqualTo(Step.DONE)

        val template = enrollment.template!!
        assertThat(template.identities).hasSize(3)
        assertThat(template.match(FaceTrace.identityWith(0.95f))).isGreaterThan(0.99f)
        assertThat(template.leftOpen).isEqualTo(0.3f)
        assertThat(template.rightClosed).isEqualTo(0.06f)
    }

    @Test
    fun bothSidesAreNeeded() {
        see(10)
        see(30, yaw = 0.25f)
        assertThat(enrollment.step).isEqualTo(Step.OTHER_SIDE)
        see(5, yaw = -0.25f)
        assertThat(enrollment.step).isEqualTo(Step.CLOSE_EYES)
    }

    @Test
    fun aBlinkDoesntEndTheClosedEyesStep() {
        seeFrontAndSides()
        repeat(5) {
            see(4, eyes = 0.06f)
            see(4)
        }
        assertThat(enrollment.step).isEqualTo(Step.CLOSE_EYES)
        assertThat(enrollment.template).isNull()
    }

    @Test
    fun eyesThatDontLookClosedAreRefused() {
        seeFrontAndSides()
        see(60, eyes = 0.18f)
        assertThat(enrollment.hint).isEqualTo(Hint.EYES_UNCLEAR)
        assertThat(enrollment.template).isNull()
    }

    @Test
    fun aSecondPersonIsNoticed() {
        see(10)
        see(20, yaw = -0.25f, likeness = 0.1f)
        assertThat(enrollment.step).isEqualTo(Step.ONE_SIDE)
        assertThat(enrollment.hint).isEqualTo(Hint.OTHER_PERSON)
    }

    @Test
    fun closedEyesDarknessAndTurnedFacesDontCountAsTheFront() {
        see(20, eyes = 0.05f)
        assertThat(enrollment.hint).isEqualTo(Hint.OPEN_EYES)
        see(20, brightness = 20f)
        assertThat(enrollment.hint).isEqualTo(Hint.TOO_DARK)
        see(20, yaw = 0.25f)
        assertThat(enrollment.hint).isEqualTo(Hint.LOOK_STRAIGHT)
        enrollment.onPicture(null, now)
        assertThat(enrollment.hint).isEqualTo(Hint.NO_FACE)
        assertThat(enrollment.progress).isEqualTo(0f)
    }
}
