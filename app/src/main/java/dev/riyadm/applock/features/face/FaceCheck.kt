package dev.riyadm.applock.features.face

/**
 * Decides from a series of camera pictures whether the owner is there and awake: the face is
 * theirs, both eyes are open, and they close and open again once. A sleeping person never has
 * open eyes, and a photo never blinks.
 *
 * All of it has to come from one uninterrupted look at one face. When the face is lost, jumps or
 * turns out to be someone else's, everything starts over.
 *
 * Not thread-safe; times are milliseconds of any clock that only goes forward.
 */
internal class FaceCheck(
    private val template: FaceTemplate,
    private val startedAt: Long,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    enum class State {
        SEARCHING, NO_FACE, TOO_FAR, TOO_DARK, NOT_FRONTAL, NOT_RECOGNISED, EYES_CLOSED, RECOGNISING, BLINK,
        PASSED, FAILED;

        val isFinal: Boolean get() = this == PASSED || this == FAILED
    }

    private enum class Blink { NOT_YET, CLOSED, DONE }

    var state = State.SEARCHING
        private set

    private var last: FaceReading? = null
    private var lastSeenAt = startedAt

    private val scores = ArrayDeque<Float>()
    private var strangerCount = 0
    private var lastIdentityAt = NEVER

    private var blink = Blink.NOT_YET
    private var openSince = NEVER
    private var closedAt = NEVER
    private var reopenedAt = NEVER
    private var confirmedAfterBlink = false
    private var notOpenSince = NEVER

    /**
     * Whether the next picture should also say who it is, which takes much longer than the rest:
     * until the owner is recognised, again after the blink, and now and then in between.
     */
    fun wantsIdentity(reading: FaceReading, now: Long): Boolean =
        !state.isFinal && reading.problem == null && template.eyesOpen(reading) &&
            (!recognised || blink == Blink.DONE || lastIdentityAt == NEVER || now - lastIdentityAt >= RECHECK_MS)

    fun onPicture(reading: FaceReading?, now: Long): State {
        if (!state.isFinal) state = next(reading, now)
        return state
    }

    private fun next(reading: FaceReading?, now: Long): State {
        if (now - startedAt >= timeoutMs) return State.FAILED
        if (reading == null) {
            if (now - lastSeenAt <= LOST_MS && last != null) return state
            startOver()
            return if (now - startedAt < LOST_MS) State.SEARCHING else State.NO_FACE
        }
        if (now - lastSeenAt > LOST_MS || last?.let(reading::jumpedFrom) == true) startOver()
        last = reading
        lastSeenAt = now

        when (reading.problem) {
            FaceReading.Problem.TOO_FAR -> return interrupted(State.TOO_FAR)
            FaceReading.Problem.TOO_DARK -> return interrupted(State.TOO_DARK)
            FaceReading.Problem.NOT_FRONTAL -> return interrupted(State.NOT_FRONTAL)
            null -> Unit
        }

        reading.identity?.let { identity ->
            lastIdentityAt = now
            val score = template.match(identity)
            // Whoever blinked has to be the owner too, not somebody who took the place of a photo.
            if (score < SAME_PERSON) restartBlink()
            if (score < STRANGER_BELOW) {
                // Not the owner on a bad picture, but somebody else.
                if (++strangerCount >= STRANGER_PICTURES) {
                    startOver()
                    last = reading
                    strangerCount = STRANGER_PICTURES
                }
                return State.NOT_RECOGNISED
            }
            scores.addLast(score)
            if (scores.size > SCORES_KEPT) scores.removeFirst()
            if (score >= SAME_PERSON) strangerCount = 0
        }

        followBlink(reading, now)
        notOpenSince = when {
            template.eyesOpen(reading) -> NEVER
            notOpenSince == NEVER -> now
            else -> notOpenSince
        }

        if (blink == Blink.DONE && reading.identity != null &&
            template.match(reading.identity) >= SAME_PERSON
        ) {
            confirmedAfterBlink = true
        }
        return when {
            recognised && confirmedAfterBlink -> State.PASSED
            // During a blink the text on screen stays as it was.
            notOpenSince != NEVER ->
                if (now - notOpenSince >= SHOW_CLOSED_MS) State.EYES_CLOSED else state
            recognised -> State.BLINK
            scores.size >= SCORES_KEPT || strangerCount > 0 -> State.NOT_RECOGNISED
            else -> State.RECOGNISING
        }
    }

    private val recognised: Boolean
        get() = scores.size >= SCORES_NEEDED && median(scores) >= SAME_PERSON

    /** Open long enough to be sure, closed for a moment, and open again. */
    private fun followBlink(reading: FaceReading, now: Long) {
        if (blink == Blink.DONE) return
        when {
            template.eyesOpen(reading) -> when (blink) {
                Blink.CLOSED -> when {
                    now - closedAt > LONG_CLOSED_MS -> restartBlink(openSince = now)
                    reopenedAt == NEVER -> reopenedAt = now
                    // The second open picture in a row: not a single misread one.
                    else -> blink = Blink.DONE
                }

                else -> {
                    if (openSince == NEVER) openSince = now
                    closedAt = NEVER
                }
            }

            template.eyesClosed(reading) -> {
                reopenedAt = NEVER
                if (blink == Blink.NOT_YET) {
                    if (openSince != NEVER && now - openSince >= OPEN_FIRST_MS) {
                        blink = Blink.CLOSED
                        closedAt = now
                    } else {
                        openSince = NEVER
                    }
                }
            }

            // Half open: on the way down or up, counts for neither.
            else -> reopenedAt = NEVER
        }
    }

    private fun restartBlink(openSince: Long = NEVER) {
        blink = Blink.NOT_YET
        this.openSince = openSince
        closedAt = NEVER
        reopenedAt = NEVER
        confirmedAfterBlink = false
    }

    /** The face can't be read right now. Who it is stays known, but a blink has to be seen whole. */
    private fun interrupted(shown: State): State {
        restartBlink()
        return shown
    }

    private fun startOver() {
        last = null
        scores.clear()
        strangerCount = 0
        lastIdentityAt = NEVER
        notOpenSince = NEVER
        restartBlink()
    }

    companion object {
        /**
         * From 9.7 million pairs of photos of different people, at most 1 in 22,000 is this alike;
         * photos of the same person taken with the same phone are mostly above 0.8.
         */
        const val SAME_PERSON = 0.55f

        const val TIMEOUT_MS = 15_000L
        private const val STRANGER_BELOW = 0.35f
        private const val STRANGER_PICTURES = 3
        private const val SCORES_NEEDED = 3
        private const val SCORES_KEPT = 5
        private const val RECHECK_MS = 400L

        private const val LOST_MS = 500L
        private const val OPEN_FIRST_MS = 150L

        /** Longer than this isn't a blink. */
        private const val LONG_CLOSED_MS = 1_500L
        private const val SHOW_CLOSED_MS = 700L
        private const val NEVER = Long.MIN_VALUE
    }
}
