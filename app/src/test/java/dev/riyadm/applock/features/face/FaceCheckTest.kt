package dev.riyadm.applock.features.face

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.features.face.FaceCheck.State
import org.junit.Test

class FaceCheckTest {

    private val template = FaceTemplate(listOf(FaceTrace.OWNER), 0.36f, 0.33f, 0.05f, 0.05f)

    /** Pictures come every 50 ms. */
    private inner class Look(timeoutMs: Long = FaceCheck.TIMEOUT_MS) {
        val check = FaceCheck(template, startedAt = 0, timeoutMs = timeoutMs)
        var now = 0L

        fun see(
            count: Int,
            eyes: Float = OPEN,
            right: Float = eyes,
            likeness: Float = 0.9f,
            x: Float = 0.5f,
            yaw: Float = 0f,
            size: Float = 0.5f,
            brightness: Float = 120f
        ): State {
            repeat(count) {
                now += 50
                val reading = FaceReading(x, 0.6f, size, 20f, yaw, eyes, right, brightness)
                check.onPicture(
                    if (check.wantsIdentity(reading, now)) reading.withIdentity(FaceTrace.identityWith(likeness))
                    else reading,
                    now
                )
            }
            return check.state
        }

        fun seeNothing(count: Int): State {
            repeat(count) {
                now += 50
                check.onPicture(null, now)
            }
            return check.state
        }
    }

    @Test
    fun theOwnerWithOpenEyesPassesAfterABlink() {
        val look = Look()
        assertThat(look.see(10)).isEqualTo(State.BLINK)
        look.see(3, eyes = SHUT)
        assertThat(look.see(4)).isEqualTo(State.PASSED)
    }

    @Test
    fun aFaceThatNeverBlinksDoesntPass() {
        val look = Look()
        look.see(250)
        assertThat(look.check.state).isEqualTo(State.BLINK)
        assertThat(look.see(60)).isEqualTo(State.FAILED)
    }

    @Test
    fun aSleepingFaceDoesntPass() {
        val look = Look()
        assertThat(look.see(40, eyes = SHUT)).isEqualTo(State.EYES_CLOSED)
        assertThat(look.see(300, eyes = SHUT)).isEqualTo(State.FAILED)
    }

    @Test
    fun heavyLidsAreNotOpenEyes() {
        val look = Look()
        look.see(40, eyes = HALF)
        look.see(3, eyes = SHUT)
        assertThat(look.see(40, eyes = HALF)).isEqualTo(State.EYES_CLOSED)
    }

    @Test
    fun oneLiftedEyelidIsNotEnough() {
        val look = Look()
        look.see(20, eyes = OPEN, right = SHUT)
        look.see(3, eyes = SHUT)
        assertThat(look.see(20, eyes = OPEN, right = SHUT)).isEqualTo(State.EYES_CLOSED)
    }

    @Test
    fun aWinkIsNotABlink() {
        val look = Look()
        look.see(10)
        look.see(3, eyes = OPEN, right = SHUT)
        assertThat(look.see(20)).isEqualTo(State.BLINK)
    }

    @Test
    fun eyesClosedForLongAreNotABlink() {
        val look = Look()
        look.see(10)
        look.see(40, eyes = SHUT)
        assertThat(look.see(20)).isEqualTo(State.BLINK)
    }

    @Test
    fun somebodyElseDoesntPass() {
        val look = Look()
        look.see(10, likeness = 0.1f)
        look.see(3, eyes = SHUT)
        assertThat(look.see(20, likeness = 0.1f)).isEqualTo(State.NOT_RECOGNISED)
    }

    @Test
    fun aRelativeWhoLooksSimilarDoesntPass() {
        val look = Look()
        look.see(10, likeness = 0.5f)
        look.see(3, eyes = SHUT)
        assertThat(look.see(20, likeness = 0.5f)).isEqualTo(State.NOT_RECOGNISED)
    }

    @Test
    fun aBlinkBySomebodyInFrontOfAPhotoDoesntCount() {
        val look = Look()
        look.see(10)
        look.see(3, eyes = SHUT)
        // The blink is over, and somebody else is there: then the photo again.
        look.see(4, likeness = 0.1f)
        assertThat(look.see(20)).isEqualTo(State.BLINK)
    }

    @Test
    fun anotherFaceStartsOver() {
        val look = Look()
        look.see(10)
        look.see(3, eyes = SHUT)
        assertThat(look.see(1, x = 0.9f)).isEqualTo(State.RECOGNISING)
        assertThat(look.see(20, x = 0.9f)).isEqualTo(State.BLINK)
    }

    @Test
    fun aFaceThatWasGoneStartsOver() {
        val look = Look()
        look.see(10)
        look.see(3, eyes = SHUT)
        assertThat(look.seeNothing(12)).isEqualTo(State.NO_FACE)
        assertThat(look.see(10)).isEqualTo(State.BLINK)
    }

    @Test
    fun aSingleMissedPictureDoesntMatter() {
        val look = Look()
        look.see(10)
        look.see(2, eyes = SHUT)
        look.seeNothing(1)
        assertThat(look.see(5)).isEqualTo(State.PASSED)
    }

    @Test
    fun itSaysWhatIsWrong() {
        assertThat(Look().see(3, size = 0.1f)).isEqualTo(State.TOO_FAR)
        assertThat(Look().see(3, brightness = 10f)).isEqualTo(State.TOO_DARK)
        assertThat(Look().see(3, yaw = 0.5f)).isEqualTo(State.NOT_FRONTAL)
    }

    @Test
    fun whoItIsIsOnlyAskedWhenItMatters() {
        val look = Look()
        val open = FaceReading(0.5f, 0.6f, 0.5f, 20f, 0f, OPEN, OPEN, 120f)
        val shut = FaceReading(0.5f, 0.6f, 0.5f, 20f, 0f, SHUT, SHUT, 120f)
        assertThat(look.check.wantsIdentity(open, 0)).isTrue()
        assertThat(look.check.wantsIdentity(shut, 0)).isFalse()
        look.see(5)
        assertThat(look.check.wantsIdentity(open, look.now + 50)).isFalse()
        assertThat(look.check.wantsIdentity(open, look.now + 500)).isTrue()
    }

    // Recorded with the real networks, 12 pictures a second for the video and 20 for the others.

    @Test
    fun aRealPersonPasses() {
        val video = FaceTrace.resource("person")
        for (from in listOf(0, 40, 80)) {
            val part = video.between(from, from + 120)
            assertThat(part.run(FaceCheck(template, part.start)).last()).isEqualTo(State.PASSED)
        }
    }

    @Test
    fun photosTiltedAndBentInFrontOfTheCameraDontPass() {
        for ((name, left, right) in PHOTOS) {
            val photo = FaceTrace.resource(name)
            val owner = FaceTemplate(listOf(FaceTrace.OWNER), left, right, left * 0.2f, right * 0.2f)
            assertThat(photo.run(FaceCheck(owner, photo.start))).doesNotContain(State.PASSED)
        }
    }

    @Test
    fun aRealFaceWithClosedEyesDoesntPass() {
        val sleeping = FaceTrace.resource("closed_eyes")
        val states = sleeping.run(FaceCheck(template, sleeping.start))
        assertThat(states).doesNotContain(State.PASSED)
        assertThat(states).doesNotContain(State.BLINK)
    }

    private companion object {
        const val OPEN = 0.34f
        const val HALF = 0.17f
        const val SHUT = 0.06f

        /** With how far the eyes on them are open. */
        val PHOTOS = listOf(Triple("photo_1", 0.157f, 0.234f), Triple("photo_2", 0.364f, 0.359f))
    }
}
