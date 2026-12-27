package dev.riyadm.applock.features.face

/**
 * Collects what [FaceTemplate] needs: the face from the front and turned a little to both sides,
 * and how the eyes look open and closed. Not thread-safe.
 */
internal class FaceEnrollment {

    enum class Step { FRONT, ONE_SIDE, OTHER_SIDE, CLOSE_EYES, DONE }

    enum class Hint { NONE, NO_FACE, TOO_FAR, TOO_DARK, LOOK_STRAIGHT, TURN_LESS, OPEN_EYES, OTHER_PERSON, EYES_UNCLEAR }

    var step = Step.FRONT
        private set
    var hint = Hint.NONE
        private set

    /** The result, once [step] is [Step.DONE]. */
    var template: FaceTemplate? = null
        private set

    private val front = mutableListOf<FloatArray>()
    private val leftOpen = mutableListOf<Float>()
    private val rightOpen = mutableListOf<Float>()
    private var frontMean: FloatArray? = null
    private var firstSideSign = 0
    private val side = mutableListOf<FloatArray>()
    private val sideMeans = mutableListOf<FloatArray>()
    private val leftClosed = mutableListOf<Float>()
    private val rightClosed = mutableListOf<Float>()
    private var closingSince: Long? = null
    private var strangerCount = 0

    /** 0..1 within the current [step]. */
    val progress: Float
        get() = when (step) {
            Step.FRONT -> front.size.toFloat() / FRONT_PICTURES
            Step.ONE_SIDE, Step.OTHER_SIDE -> side.size.toFloat() / SIDE_PICTURES
            Step.CLOSE_EYES -> leftClosed.size.toFloat() / CLOSED_PICTURES
            Step.DONE -> 1f
        }.coerceIn(0f, 1f)

    fun wantsIdentity(reading: FaceReading): Boolean = when (step) {
        Step.FRONT -> isFront(reading) && looksOpen(reading)
        Step.ONE_SIDE, Step.OTHER_SIDE -> isWantedSide(reading)
        Step.CLOSE_EYES, Step.DONE -> false
    }

    fun onPicture(reading: FaceReading?, now: Long) {
        hint = when {
            step == Step.DONE -> Hint.NONE
            reading == null -> Hint.NO_FACE
            reading.size < FaceReading.MIN_SIZE -> Hint.TOO_FAR
            // Brighter than unlocking needs it, so that the saved face is a good one.
            reading.brightness < MIN_BRIGHTNESS -> Hint.TOO_DARK
            else -> collect(reading, now)
        }
    }

    private fun collect(reading: FaceReading, now: Long): Hint = when (step) {
        Step.FRONT -> collectFront(reading)
        Step.ONE_SIDE, Step.OTHER_SIDE -> collectSide(reading)
        Step.CLOSE_EYES -> collectClosed(reading, now)
        Step.DONE -> Hint.NONE
    }

    private fun collectFront(reading: FaceReading): Hint {
        if (!isFront(reading)) return Hint.LOOK_STRAIGHT
        if (!looksOpen(reading)) return Hint.OPEN_EYES
        val identity = reading.identity ?: return Hint.NONE
        val sofar = meanDirection(front)
        if (sofar != null && similarity(sofar, identity) < SAME_VIEW) {
            // Somebody else, or the first pictures were bad: collect again.
            front.clear()
            leftOpen.clear()
            rightOpen.clear()
        }
        front += identity
        leftOpen += reading.leftEye
        rightOpen += reading.rightEye
        if (front.size >= FRONT_PICTURES) {
            frontMean = meanDirection(front)
            step = Step.ONE_SIDE
        }
        return Hint.NONE
    }

    private fun collectSide(reading: FaceReading): Hint {
        if (reading.yaw in -SIDE_MAX_YAW..SIDE_MAX_YAW && reading.presence >= FaceReading.MIN_PRESENCE) {
            if (!isWantedSide(reading)) return Hint.NONE
        } else {
            return Hint.TURN_LESS
        }
        val identity = reading.identity ?: return Hint.NONE
        if (similarity(frontMean ?: return Hint.NONE, identity) < SAME_PERSON_TURNED) {
            return if (++strangerCount > STRANGER_PICTURES) Hint.OTHER_PERSON else Hint.NONE
        }
        strangerCount = 0
        if (step == Step.ONE_SIDE && side.isEmpty()) firstSideSign = signOf(reading.yaw)
        side += identity
        if (side.size >= SIDE_PICTURES) {
            meanDirection(side)?.let(sideMeans::add)
            side.clear()
            step = if (step == Step.ONE_SIDE) Step.OTHER_SIDE else Step.CLOSE_EYES
        }
        return Hint.NONE
    }

    private fun collectClosed(reading: FaceReading, now: Long): Hint {
        if (reading.yaw !in -FaceReading.MAX_YAW..FaceReading.MAX_YAW) return Hint.LOOK_STRAIGHT
        val left = median(leftOpen)
        val right = median(rightOpen)
        val closed = reading.leftEye < left * MAYBE_CLOSED && reading.rightEye < right * MAYBE_CLOSED
        if (!closed) {
            closingSince = null
            leftClosed.clear()
            rightClosed.clear()
            return Hint.NONE
        }
        val since = closingSince ?: now.also { closingSince = it }
        // The lids are still moving.
        if (now - since < SETTLE_MS) return Hint.NONE
        leftClosed += reading.leftEye
        rightClosed += reading.rightEye
        if (leftClosed.size < CLOSED_PICTURES || now - since < CLOSED_MS) return Hint.NONE
        val leftShut = median(leftClosed)
        val rightShut = median(rightClosed)
        if (leftShut > left * CLEARLY_CLOSED || rightShut > right * CLEARLY_CLOSED) return Hint.EYES_UNCLEAR
        val views = listOfNotNull(frontMean) + sideMeans
        template = FaceTemplate(views, left, right, leftShut, rightShut)
        step = Step.DONE
        return Hint.NONE
    }

    private fun isFront(reading: FaceReading) =
        reading.yaw in -FRONT_MAX_YAW..FRONT_MAX_YAW && reading.presence >= FRONT_PRESENCE

    private fun looksOpen(reading: FaceReading) = reading.leftEye >= ANY_OPEN && reading.rightEye >= ANY_OPEN

    private fun isWantedSide(reading: FaceReading): Boolean {
        val turned = if (reading.yaw < 0) -reading.yaw else reading.yaw
        if (turned !in SIDE_MIN_YAW..SIDE_MAX_YAW || reading.presence < FaceReading.MIN_PRESENCE) return false
        val sign = signOf(reading.yaw)
        return when (step) {
            Step.ONE_SIDE -> side.isEmpty() || sign == firstSideSign
            Step.OTHER_SIDE -> sign != firstSideSign
            else -> false
        }
    }

    private fun signOf(yaw: Float) = if (yaw < 0) -1 else 1

    private companion object {
        const val FRONT_PICTURES = 10
        const val SIDE_PICTURES = 5
        const val CLOSED_PICTURES = 6
        const val MIN_BRIGHTNESS = 45f

        const val FRONT_MAX_YAW = 0.13f
        const val FRONT_PRESENCE = 12f
        const val SIDE_MIN_YAW = 0.16f
        const val SIDE_MAX_YAW = 0.45f

        const val SAME_VIEW = 0.6f
        const val SAME_PERSON_TURNED = 0.5f
        const val STRANGER_PICTURES = 5

        /** Eye opening by width that nobody's closed eye reaches; narrow eyes are about 0.18 open. */
        const val ANY_OPEN = 0.14f
        const val MAYBE_CLOSED = 0.65f
        const val CLEARLY_CLOSED = 0.55f
        const val SETTLE_MS = 300L
        const val CLOSED_MS = 1_000L
    }
}
