package dev.riyadm.applock.features.recovery.domain

import com.google.common.truth.Truth.assertThat
import dev.riyadm.applock.core.utils.SecurityUtils
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RecoveryCodeTest {

    private val sample = "ABCDEFGHJKMNPQRS"

    @Test
    fun alphabet_hasNoLookAlikesOrDuplicates() {
        val alphabet = RecoveryCode.ALPHABET
        assertThat(alphabet.toSet()).hasSize(alphabet.length)
        assertThat(alphabet.length).isEqualTo(30)
        "01ILOU".forEach { assertThat(alphabet).doesNotContain(it.toString()) }
        assertThat(alphabet.all { it.isDigit() || it in 'A'..'Z' }).isTrue()
    }

    @Test
    fun entropy_isAtLeast75Bits() {
        assertThat(RecoveryCode.LENGTH).isEqualTo(16)
        assertThat(RecoveryCode.ENTROPY_BITS).isAtLeast(75.0)
    }

    @Test
    fun generate_isWellFormed() {
        repeat(200) {
            val code = RecoveryCode.generate()
            assertThat(code).hasLength(RecoveryCode.LENGTH)
            assertThat(code.all { it in RecoveryCode.ALPHABET }).isTrue()
            assertThat(RecoveryCode.isWellFormed(code)).isTrue()
            assertThat(RecoveryCode.normalize(code)).isEqualTo(code)
        }
    }

    @Test
    fun generate_isUniqueAndUsesTheWholeAlphabetEvenly() {
        val codes = List(2000) { RecoveryCode.generate() }
        assertThat(codes.toSet()).hasSize(codes.size)

        val counts = codes.joinToString("").groupingBy { it }.eachCount()
        assertThat(counts.keys).containsExactlyElementsIn(RecoveryCode.ALPHABET.toList())
        // 32000 symbols over 30 values: about 1067 each. Bounds are far outside random noise.
        counts.values.forEach { assertThat(it).isIn(800..1350) }
    }

    @Test
    fun format_groupsInFours() {
        assertThat(RecoveryCode.format(sample)).isEqualTo("ABCD-EFGH-JKMN-PQRS")
        assertThat(RecoveryCode.format("abcd efgh jkmn pqrs")).isEqualTo("ABCD-EFGH-JKMN-PQRS")
        val code = RecoveryCode.generate()
        assertThat(RecoveryCode.normalize(RecoveryCode.format(code))).isEqualTo(code)
    }

    @Test
    fun normalize_ignoresCaseSpacesAndSeparators() {
        listOf(
            "ABCD-EFGH-JKMN-PQRS",
            "abcd-efgh-jkmn-pqrs",
            "  AbCd EfGh  jKmN pQrS ",
            "ABCD–EFGH—JKMN_PQRS",
            "ABCD.EFGH/JKMN:PQRS",
            "ABCD\tEFGH\nJKMN PQRS",
            " ABCDEFGHJKMNPQRS ",
        ).forEach { assertThat(RecoveryCode.normalize(it)).isEqualTo(sample) }
    }

    @Test
    fun normalize_isLocaleIndependent() {
        // Turkish dotted/dotless i must not turn a typo into a valid character.
        assertThat(RecoveryCode.normalize("i")).isEqualTo("I")
        assertThat(RecoveryCode.isWellFormed(RecoveryCode.normalize("ABCDEFGHJKMNPQRi"))).isFalse()
    }

    @Test
    fun isWellFormed_rejectsWrongLengthAndCharacters() {
        assertThat(RecoveryCode.isWellFormed(sample)).isTrue()
        assertThat(RecoveryCode.isWellFormed("")).isFalse()
        assertThat(RecoveryCode.isWellFormed(sample.dropLast(1))).isFalse()
        assertThat(RecoveryCode.isWellFormed(sample + "A")).isFalse()
        listOf('0', '1', 'I', 'L', 'O', 'U').forEach {
            assertThat(RecoveryCode.isWellFormed(sample.dropLast(1) + it)).isFalse()
        }
        // normalize() is expected first; separators are not part of a code.
        assertThat(RecoveryCode.isWellFormed("ABCD-EFGH-JKMN-PQRS")).isFalse()
    }

    @Test
    fun hash_isPbkdf2AndDoesNotContainTheCode() {
        val code = RecoveryCode.generate()
        val hash = RecoveryCode.hash(RecoveryCode.format(code).lowercase())
        assertThat(SecurityUtils.isPbkdf2Hash(hash)).isTrue()
        assertThat(SecurityUtils.needsRehash(hash)).isFalse()
        assertThat(hash).doesNotContain(code)
        assertThat(RecoveryCode.hash(code)).isNotEqualTo(hash) // salted
    }

    @Test
    fun verify_acceptsTheCodeInAnyTypedForm() {
        val code = RecoveryCode.generate()
        val hash = RecoveryCode.hash(code)
        assertThat(RecoveryCode.verify(code, hash)).isTrue()
        assertThat(RecoveryCode.verify(RecoveryCode.format(code), hash)).isTrue()
        assertThat(RecoveryCode.verify(RecoveryCode.format(code).lowercase(), hash)).isTrue()
        assertThat(RecoveryCode.verify(code.chunked(4).joinToString("  "), hash)).isTrue()
    }

    @Test
    fun verify_rejectsWrongMalformedAndMissing() {
        val code = RecoveryCode.generate()
        val hash = RecoveryCode.hash(code)
        val last = code.last()
        val other = RecoveryCode.ALPHABET.first { it != last }
        assertThat(RecoveryCode.verify(code.dropLast(1) + other, hash)).isFalse()
        assertThat(RecoveryCode.verify(code.dropLast(1), hash)).isFalse()
        assertThat(RecoveryCode.verify("", hash)).isFalse()
        assertThat(RecoveryCode.verify(code, null)).isFalse()
        assertThat(RecoveryCode.verify(code, "")).isFalse()
        assertThat(RecoveryCode.verify(code, "not a hash")).isFalse()
        assertThat(RecoveryCode.verify(code, RecoveryCode.hash(RecoveryCode.generate()))).isFalse()
    }
}
