package dev.riyadm.applock.features.recovery.domain

import dev.riyadm.applock.core.utils.SecurityUtils
import java.security.SecureRandom
import kotlin.math.ln

/**
 * Offline recovery code for a forgotten PIN, pattern or password.
 *
 * A code is [GROUPS] groups of [GROUP_SIZE] characters from [ALPHABET], which leaves out
 * characters that are easy to mix up when copied by hand (0/O, 1/I/L, U/V). Only a PBKDF2 hash
 * of the normalised code is stored; the code itself is shown once and never again.
 */
object RecoveryCode {

    /** 30 symbols: digits 2-9 and A-Z without I, L, O and U. */
    const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val GROUPS = 4
    const val GROUP_SIZE = 4
    const val LENGTH = GROUPS * GROUP_SIZE
    private const val SEPARATOR = '-'

    /** Bits of entropy in one code (about 78). */
    val ENTROPY_BITS: Double = LENGTH * ln(ALPHABET.length.toDouble()) / ln(2.0)

    private val secureRandom by lazy { SecureRandom() }

    /** A new random code, normalised (no separators). */
    fun generate(random: SecureRandom = secureRandom): String =
        buildString(LENGTH) {
            repeat(LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        }

    /** Groups a code for display, e.g. `ABCD-EFGH-JKMN-PQRS`. */
    fun format(code: String): String =
        normalize(code).chunked(GROUP_SIZE).joinToString(SEPARATOR.toString())

    /**
     * Reduces typed or pasted input to the stored form: upper case, with spaces, dashes and any
     * other separators removed.
     */
    fun normalize(input: String): String =
        input.filter { it.isLetterOrDigit() }.uppercase()

    /** True if [normalized] has the length and characters of a code; anything else can't match. */
    fun isWellFormed(normalized: String): Boolean =
        normalized.length == LENGTH && normalized.all { it in ALPHABET }

    /** Hash to store for [code]. */
    fun hash(code: String): String = SecurityUtils.hashPassword(normalize(code))

    /** Checks typed [input] against a stored [hash]. Malformed input is rejected without hashing. */
    fun verify(input: String, hash: String?): Boolean {
        if (hash.isNullOrBlank()) return false
        val normalized = normalize(input)
        if (!isWellFormed(normalized)) return false
        return SecurityUtils.verifyPassword(normalized, hash)
    }
}
