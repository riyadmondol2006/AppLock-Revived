package dev.riyadm.applock.services.recents

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RecentsCardsTest {

    private val screen = CardRect(0, 0, 1080, 2400)
    private val contacts = "com.google.android.contacts"
    private val clock = "com.google.android.deskclock"
    private val labels = mapOf(contacts to setOf("Contacts"), clock to setOf("Clock"))

    private fun node(
        id: String? = null, text: String? = null, description: String? = null,
        bounds: CardRect = screen, children: List<RecentsNode> = emptyList(),
    ) = RecentsNode(id, text, description, bounds, children)

    /** What Pixel Launcher reports on Android 15 with Contacts in the middle and Clock cut off left. */
    private fun pixelRecents(withPreviews: Boolean = true): RecentsNode {
        fun card(name: String, left: Int, right: Int) = node(
            id = "task", description = name, bounds = CardRect(left, 207, right, 2006),
            children = listOf(node(id = "icon", bounds = CardRect(left, 207, left + 126, 333))) +
                    if (withPreviews) listOf(node(id = "snapshot", bounds = CardRect(left, 375, right, 2006)))
                    else emptyList()
        )
        return node(
            id = "overview_panel",
            children = listOf(
                card("Clock", 0, 131),
                card("Contacts", 173, 907),
                node(description = "Home", bounds = CardRect(0, 128, 1080, 2337))
            )
        )
    }

    @Test
    fun coversOnlyThePreviewOfTheLockedApp() {
        val found = RecentsCards.find(pixelRecents(), screen, mapOf(contacts to setOf("Contacts")))
        assertThat(found).containsExactly(HiddenCard(contacts, CardRect(173, 375, 907, 2006)))
    }

    @Test
    fun coversCardsCutOffByTheScreenEdge() {
        val found = RecentsCards.find(pixelRecents(), screen, labels)
        assertThat(found).contains(HiddenCard(clock, CardRect(0, 375, 131, 2006)))
        assertThat(found).hasSize(2)
    }

    @Test
    fun previewsMissingFromTheTree_areTakenFromTheList() {
        val previews = listOf(CardRect(0, 375, 131, 2006), CardRect(173, 375, 907, 2006))
        val found = RecentsCards.find(pixelRecents(withPreviews = false), screen, labels, previews)
        assertThat(found).containsExactly(
            HiddenCard(clock, CardRect(0, 375, 131, 2006)), HiddenCard(contacts, CardRect(173, 375, 907, 2006))
        )
    }

    @Test
    fun withoutAnyPreview_theWholeCardIsCovered() {
        val found = RecentsCards.find(pixelRecents(withPreviews = false), screen, labels)
        assertThat(found).contains(HiddenCard(contacts, CardRect(173, 207, 907, 2006)))
    }

    @Test
    fun aPreviewThatDoesNotSpanTheCard_isNotTrusted() {
        val stale = listOf(CardRect(400, 375, 907, 2006))
        val found = RecentsCards.find(
            pixelRecents(withPreviews = false), screen, mapOf(contacts to setOf("Contacts")), stale
        )
        assertThat(found).containsExactly(HiddenCard(contacts, CardRect(173, 207, 907, 2006)))
    }

    @Test
    fun nothingIsCoveredWhenNoLockedAppIsInRecents() {
        assertThat(RecentsCards.find(pixelRecents(), screen, mapOf("a.b" to setOf("Bank")))).isEmpty()
        assertThat(RecentsCards.find(pixelRecents(), screen, emptyMap())).isEmpty()
    }

    @Test
    fun theBackdrop_isNeverTakenForACard() {
        assertThat(RecentsCards.find(pixelRecents(), screen, mapOf("a.home" to setOf("Home")))).isEmpty()
    }

    @Test
    fun aCardWithoutAName_isCoveredUntilTheNameIsKnown() {
        val unnamed = node(id = "task", bounds = CardRect(173, 207, 907, 2006))
        val panel = node(id = "overview_panel", children = listOf(unnamed))
        assertThat(RecentsCards.find(panel, screen, labels).map { it.packageName })
            .containsExactly(RecentsCards.UNKNOWN_OWNER)
        // Without anything to hide there is no reason to cover it.
        assertThat(RecentsCards.find(panel, screen, emptyMap())).isEmpty()
    }

    @Test
    fun aCardStillAtFullSize_isCovered() {
        // Opening Recents from an app starts with its card filling the screen.
        val panel = node(id = "overview_panel", children = listOf(node(id = "task", description = "Contacts")))
        assertThat(RecentsCards.find(panel, screen, labels)).containsExactly(HiddenCard(contacts, screen))
    }

    @Test
    fun sidewaysRecents_coversTheCardPeekingInAtTheBottom() {
        val landscape = CardRect(0, 0, 2400, 1080)
        val peeking = CardRect(375, 949, 2006, 1080)
        val panel = node(
            id = "overview_panel", bounds = landscape,
            children = listOf(
                node(id = "task", description = "Settings", bounds = CardRect(207, 173, 2006, 907)),
                node(id = "task", description = "Contacts", bounds = peeking)
            )
        )
        assertThat(RecentsCards.find(panel, landscape, labels)).containsExactly(HiddenCard(contacts, peeking))
    }

    /** Android 13 (stock and Motorola): cards have no id; they are built around their pictures. */
    private fun cardAroundPicture(name: String?, vararg pictures: RecentsNode) = node(
        id = RecentsCards.QUICKSTEP_CARD_IDS.first(), description = name,
        bounds = RecentsCards.unionOf(pictures.map { it.bounds }), children = pictures.toList()
    )

    @Test
    fun android13_coversThePictureOfTheLockedApp() {
        val mine = CardRect(182, 390, 898, 1941)
        val panel = node(
            id = "overview_panel",
            children = listOf(
                cardAroundPicture("Contacts", node(id = "snapshot", bounds = mine)),
                cardAroundPicture("Settings", node(id = "snapshot", bounds = CardRect(0, 390, 138, 1941)))
            )
        )
        assertThat(RecentsCards.find(panel, screen, labels)).containsExactly(HiddenCard(contacts, mine))
    }

    @Test
    fun android13_aPictureNobodyClaimsIsCovered() {
        val picture = CardRect(182, 390, 898, 1941)
        val panel = node(
            id = "overview_panel",
            children = listOf(cardAroundPicture(null, node(id = "snapshot", bounds = picture)))
        )
        assertThat(RecentsCards.find(panel, screen, labels))
            .containsExactly(HiddenCard(RecentsCards.UNKNOWN_OWNER, picture))
    }

    @Test
    fun android13_bothHalvesOfAPairAreCovered() {
        val top = CardRect(182, 390, 898, 1150)
        val bottom = CardRect(182, 1170, 898, 1941)
        val panel = node(
            id = "overview_panel",
            children = listOf(
                cardAroundPicture(
                    "Settings", node(id = "snapshot", bounds = top), node(id = "bottomright_snapshot", bounds = bottom)
                )
            )
        )
        val found = RecentsCards.find(panel, screen, labels, secondPreviews = listOf(bottom))
        assertThat(found.map { it.bounds }).containsExactly(top, bottom)
    }

    @Test
    fun cardsBesideTheScreenDontCount() {
        assertThat(RecentsCards.isOnScreen(CardRect(182, 390, 898, 1941), screen)).isTrue()
        assertThat(RecentsCards.isOnScreen(CardRect(0, 390, 138, 1941), screen)).isTrue()
        // What launchers report for a card that is scrolled out on the left, and for an empty one.
        assertThat(RecentsCards.isOnScreen(CardRect(0, 390, -622, 1941), screen)).isFalse()
        assertThat(RecentsCards.isOnScreen(CardRect(1080, 390, 1800, 1941), screen)).isFalse()
        assertThat(RecentsCards.isOnScreen(CardRect(0, 0, 0, 0), screen)).isFalse()
    }

    @Test
    fun titleInsideACard_coversTheCardAroundIt() {
        val card = CardRect(100, 400, 900, 2000)
        val panel = node(
            id = "recents_container",
            children = listOf(
                node(
                    bounds = card,
                    children = listOf(node(text = "Contacts", bounds = CardRect(120, 410, 400, 470)))
                )
            )
        )
        assertThat(RecentsCards.find(panel, screen, labels)).containsExactly(HiddenCard(contacts, card))
    }

    @Test
    fun splitScreenPair_coversBothPreviews() {
        val top = CardRect(173, 375, 907, 1180)
        val bottom = CardRect(173, 1200, 907, 2006)
        val panel = node(
            id = "overview_panel",
            children = listOf(
                node(
                    id = "task", description = "Clock, Chrome", bounds = CardRect(173, 207, 907, 2006),
                    children = listOf(node(id = "snapshot", bounds = top), node(id = "bottomright_snapshot", bounds = bottom))
                )
            )
        )
        assertThat(RecentsCards.find(panel, screen, labels).map { it.bounds }).containsExactly(top, bottom)
    }

    @Test
    fun splitScreenPair_isCoveredEvenWhenNamedAfterTheOtherApp() {
        // Pixel Launcher on Android 15: Contacts below Settings, but the card only says "Settings".
        val top = CardRect(173, 375, 907, 1225)
        val bottom = CardRect(173, 1243, 907, 2006)
        val left = node(id = "task", description = "Chrome", bounds = CardRect(0, 207, 131, 2006))
        val pair = node(id = "task", description = "Settings", bounds = CardRect(173, 207, 907, 2006))
        val panel = node(id = "overview_panel", children = listOf(left, pair))
        val found = RecentsCards.find(
            panel, screen, labels,
            previews = listOf(CardRect(0, 375, 131, 2006), top), secondPreviews = listOf(bottom)
        )
        assertThat(found.map { it.bounds }).containsExactly(top, bottom)
    }

    @Test
    fun android17Cards_areRecognisedByTheirNewIds() {
        val preview = CardRect(173, 375, 907, 2006)
        val single = node(id = "task_view_single", description = "Contacts", bounds = CardRect(173, 207, 907, 2006))
        val other = node(id = "task_view_single", description = "Chrome", bounds = CardRect(0, 207, 131, 2006))
        val panel = node(id = "overview_panel", children = listOf(other, single))
        val previews = listOf(CardRect(0, 375, 131, 2006), preview)
        assertThat(RecentsCards.find(panel, screen, labels, previews)).containsExactly(HiddenCard(contacts, preview))
    }

    @Test
    fun android17Groups_areAlwaysCovered() {
        val top = CardRect(173, 375, 907, 1225)
        val bottom = CardRect(173, 1243, 907, 2006)
        val pair = node(id = "task_view_grouped", description = "Settings", bounds = CardRect(173, 207, 907, 2006))
        val desktop = node(id = "task_view_desktop", description = "Desktop", bounds = CardRect(949, 207, 1080, 2006))
        val panel = node(id = "overview_panel", children = listOf(pair, desktop))
        assertThat(RecentsCards.find(panel, screen, labels, listOf(top, bottom)).map { it.bounds })
            .containsExactly(top, bottom, desktop.bounds)
        assertThat(RecentsCards.find(panel, screen, emptyMap(), listOf(top, bottom))).isEmpty()
    }

    @Test
    fun halfOfAPair_isNeverTakenForTheWholeCard() {
        val card = CardRect(173, 207, 907, 2006)
        val panel = node(id = "overview_panel", children = listOf(node(id = "task", description = "Contacts", bounds = card)))
        val found = RecentsCards.find(panel, screen, labels, previews = listOf(CardRect(173, 375, 907, 1225)))
        assertThat(found).containsExactly(HiddenCard(contacts, card))
    }

    @Test
    fun mentions_matchesWholeWordsOnly() {
        assertThat(RecentsCards.mentions("Clock", "Clock")).isTrue()
        assertThat(RecentsCards.mentions("Work Clock", "Clock")).isTrue()
        assertThat(RecentsCards.mentions("Google Gemini", "Gemini")).isTrue()
        assertThat(RecentsCards.mentions("Clock, 5 mins left today", "Clock")).isTrue()
        assertThat(RecentsCards.mentions("clock", "Clock")).isTrue()
        assertThat(RecentsCards.mentions("Clockwork", "Clock")).isFalse()
        assertThat(RecentsCards.mentions("Clockwork Clock", "Clock")).isTrue()
        assertThat(RecentsCards.mentions(null, "Clock")).isFalse()
        assertThat(RecentsCards.mentions("Clock", " ")).isFalse()
    }

    @Test
    fun mentions_ignoresDirectionMarksAndOddSpaces() {
        assertThat(RecentsCards.mentions("⁨My  Bank⁩", "My Bank")).isTrue()
        assertThat(RecentsCards.mentions("‏ساعت", "ساعت")).isTrue()
    }

    @Test
    fun panelIds() {
        assertThat(RecentsCards.isPanelId("overview_panel")).isTrue()
        assertThat(RecentsCards.isPanelId("recents_view")).isTrue()
        assertThat(RecentsCards.isPanelId("workspace")).isFalse()
        assertThat(RecentsCards.isPanelId(null)).isFalse()
    }

    @Test
    fun padding_growsWithMovementAndDisappearsAtRest() {
        val rest = CardRect(100, 100, 500, 900)
        assertThat(RecentsCards.padForMotion(rest, rest, 20, 300)).isEqualTo(rest)
        assertThat(RecentsCards.padForMotion(rest, null, 20, 300)).isEqualTo(CardRect(80, 80, 520, 920))
        val moved = CardRect(150, 100, 550, 900)
        assertThat(RecentsCards.padForMotion(moved, rest, 20, 300)).isEqualTo(CardRect(50, 100, 650, 900))
        assertThat(RecentsCards.padForMotion(moved, rest, 20, 30)).isEqualTo(CardRect(120, 100, 580, 900))
    }

    @Test
    fun bleed_onlyOnEdgesTheCardTouches() {
        assertThat(RecentsCards.bleedOffScreen(CardRect(0, 375, 131, 2006), screen, 50))
            .isEqualTo(CardRect(-50, 375, 131, 2006))
        assertThat(RecentsCards.bleedOffScreen(CardRect(173, 375, 907, 2006), screen, 50))
            .isEqualTo(CardRect(173, 375, 907, 2006))
    }
}
