package dev.riyadm.applock.services.recents

import kotlin.math.abs

/** Screen rectangle in pixels; kept free of android.graphics so the rules can be unit-tested. */
data class CardRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong() * height
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun contains(x: Int, y: Int): Boolean = x in left..right && y in top..bottom
}

/** The parts of an accessibility node that matter for finding Recents cards. [id] has no package prefix. */
class RecentsNode(
    val id: String?,
    val text: String?,
    val description: String?,
    val bounds: CardRect,
    val children: List<RecentsNode> = emptyList(),
)

/** A preview on the Recents screen that belongs to [packageName] and has to be covered. */
data class HiddenCard(val packageName: String, val bounds: CardRect)

/**
 * Finds the previews of locked apps on the Recents screen.
 *
 * Android shows a picture of an app's last screen there, and an app can only blank its own. So
 * the previews are located through the launcher's accessibility nodes and covered from outside.
 * Launchers built on Android's own Recents (Quickstep) name each card after its app and put the
 * picture in a `snapshot` view; for others, any card-sized view that carries the app's name counts.
 */
object RecentsCards {

    /** Package of the view names in Android's own launcher, and in some that were renamed. */
    const val QUICKSTEP_NAMESPACE = "com.android.launcher3"

    /** View that holds the cards in launchers based on Quickstep. */
    const val QUICKSTEP_PANEL_ID = "overview_panel"

    /**
     * A card in those launchers. Up to Android 15 every card is a `task`, split-screen pairs
     * included; newer versions (seen on Android 17) have a name for each kind, and Android 13
     * has none at all, only for the [QUICKSTEP_PREVIEW_ID] in it.
     */
    val QUICKSTEP_CARD_IDS = listOf("task", "task_view_single")

    /** Cards that stand for several apps: a split-screen pair or a desktop. */
    val QUICKSTEP_GROUP_CARD_IDS = listOf("task_view_grouped", "task_view_desktop")

    /** The picture inside each card in those launchers. */
    const val QUICKSTEP_PREVIEW_ID = "snapshot"

    /** The second picture of a split-screen pair; gone in versions with [QUICKSTEP_GROUP_CARD_IDS]. */
    const val QUICKSTEP_SECOND_PREVIEW_ID = "bottomright_snapshot"

    /** Buttons below the cards ("Screenshot", "Select") that act on the preview itself. */
    const val QUICKSTEP_ACTIONS_ID = "overview_actions_view"

    /** [HiddenCard.packageName] of a card whose app isn't known yet. */
    const val UNKNOWN_OWNER = ""

    /** A card is at least this share of the screen height; titles, icons and buttons are smaller. */
    private const val MIN_CARD_HEIGHT = 0.15f

    /** A childless view at least this wide is a backdrop (e.g. the "Home" strip), not a card. */
    private const val BACKDROP_WIDTH = 0.95f

    /** The previews of a card fill at least this share of it; the rest is the app icon above. */
    private const val MIN_PREVIEW_AREA = 0.8f

    private fun isCardId(id: String?): Boolean = id in QUICKSTEP_CARD_IDS || id in QUICKSTEP_GROUP_CARD_IDS

    fun isPanelId(id: String?): Boolean =
        id != null && (id == QUICKSTEP_PANEL_ID || id.contains("recents", ignoreCase = true))

    private fun isPreviewId(id: String?): Boolean =
        id != null && (id.contains("snapshot", ignoreCase = true) || id.contains("thumbnail", ignoreCase = true))

    /**
     * The previews under [panel] that belong to an app in [labels] (package to the names it may
     * be shown under). A split-screen pair is covered as a whole when either app has to be hidden.
     *
     * [previews] are pictures known to be on screen but missing from the tree (launchers mark them
     * as unimportant for accessibility). With neither, the whole card is covered.
     *
     * [secondPreviews] are the ones that make a card a split-screen pair. Launchers name a pair
     * after only one of its apps, so it is always covered: the other one could be locked. The same
     * goes for the other [QUICKSTEP_GROUP_CARD_IDS].
     */
    fun find(
        panel: RecentsNode,
        screen: CardRect,
        labels: Map<String, Set<String>>,
        previews: List<CardRect> = emptyList(),
        secondPreviews: List<CardRect> = emptyList(),
    ): List<HiddenCard> {
        if (labels.isEmpty() || screen.isEmpty) return emptyList()
        val found = LinkedHashSet<HiddenCard>()
        val path = ArrayList<RecentsNode>()

        fun visit(node: RecentsNode) {
            val owner = ownerOf(node, labels)
                ?: UNKNOWN_OWNER.takeIf { isGroup(node, secondPreviews) }
            if (owner != null) {
                val card = cardFor(node, path, panel, screen)
                if (card != null) previewsOf(card, previews + secondPreviews).forEach { found.add(HiddenCard(owner, it)) }
            }
            path.add(node)
            node.children.forEach(::visit)
            path.removeAt(path.size - 1)
        }
        panel.children.forEach(::visit)
        return found.toList()
    }

    private fun ownerOf(node: RecentsNode, labels: Map<String, Set<String>>): String? {
        // The launcher fills in the name a moment after the card appears. Until then it could be
        // anyone's, so it is treated like a locked app's.
        if (isCardId(node.id) && !hasAnyName(node)) return UNKNOWN_OWNER
        return labels.entries.firstOrNull { (_, names) ->
            names.any { mentions(node.description, it) || mentions(node.text, it) }
        }?.key
    }

    private fun isGroup(card: RecentsNode, secondPreviews: List<CardRect>): Boolean =
        card.id in QUICKSTEP_GROUP_CARD_IDS ||
                isCardId(card.id) && secondPreviews.any { !it.isEmpty && isInside(it, card.bounds) }

    private fun hasAnyName(node: RecentsNode): Boolean =
        !node.description.isNullOrBlank() || !node.text.isNullOrBlank() || node.children.any(::hasAnyName)

    /** The card [node] names: itself when card-sized, else the closest card-sized view around it. */
    private fun cardFor(
        node: RecentsNode,
        ancestors: List<RecentsNode>,
        panel: RecentsNode,
        screen: CardRect,
    ): RecentsNode? {
        if (isCardSized(node, screen)) return node
        return ancestors.lastOrNull { it !== panel && isCardSized(it, screen) }
    }

    private fun isCardSized(node: RecentsNode, screen: CardRect): Boolean {
        val bounds = node.bounds
        if (bounds.isEmpty) return false
        // Known to be a card, however little of it is on screen (sideways, they scroll vertically).
        if (isCardId(node.id)) return true
        if (bounds.height < screen.height * MIN_CARD_HEIGHT) return false
        return node.children.isNotEmpty() || bounds.width < screen.width * BACKDROP_WIDTH
    }

    /** The picture(s) inside [card], or the whole card when the launcher doesn't expose them. */
    private fun previewsOf(card: RecentsNode, known: List<CardRect>): List<CardRect> {
        val inTree = ArrayList<CardRect>()
        fun collect(node: RecentsNode) {
            if (isPreviewId(node.id) && !node.bounds.isEmpty) inTree.add(node.bounds)
            else node.children.forEach(::collect)
        }
        collect(card)
        if (inTree.isNotEmpty()) return inTree
        val inside = known.filter { !it.isEmpty && isInside(it, card.bounds) }
        // The two were read one after the other while the card moved: a preview that doesn't span
        // it can't be trusted, and covering too much is the safe side.
        return if (inside.isNotEmpty() && inside.sumOf { it.area } >= card.bounds.area * MIN_PREVIEW_AREA) {
            inside
        } else {
            listOf(card.bounds)
        }
    }

    private fun isInside(inner: CardRect, outer: CardRect): Boolean =
        outer.contains((inner.left + inner.right) / 2, (inner.top + inner.bottom) / 2)

    /**
     * Whether [text] contains [label] as whole words. Cards read "Clock", but also "Work Clock",
     * "Google Gemini" or "Clock, 5 mins left today".
     */
    fun mentions(text: String?, label: String): Boolean {
        val haystack = normalize(text ?: return false)
        val needle = normalize(label)
        if (needle.isEmpty()) return false
        var start = haystack.indexOf(needle, ignoreCase = true)
        while (start >= 0) {
            val end = start + needle.length
            val startsWord = start == 0 || !haystack[start - 1].isLetterOrDigit() || !needle.first().isLetterOrDigit()
            val endsWord = end == haystack.length || !haystack[end].isLetterOrDigit() || !needle.last().isLetterOrDigit()
            if (startsWord && endsWord) return true
            start = haystack.indexOf(needle, start + 1, ignoreCase = true)
        }
        return false
    }

    /** Drops invisible direction marks and evens out spaces, which launchers add around names. */
    private fun normalize(text: String): String = buildString(text.length) {
        for (char in text) {
            when {
                char in '​'..'‏' || char in '‪'..'‮' || char in '⁦'..'⁩' -> Unit
                char.isWhitespace() || char == ' ' -> if (isNotEmpty() && last() != ' ') append(' ')
                else -> append(char)
            }
        }
    }.trim()

    /**
     * [bounds] widened by how far the card moved since the last look, to both sides: the cover is
     * drawn a frame or two after the position was read, and must not trail behind.
     */
    fun padForMotion(bounds: CardRect, previous: CardRect?, firstPadding: Int, maxPadding: Int): CardRect {
        val padX: Int
        val padY: Int
        if (previous == null) {
            padX = firstPadding
            padY = firstPadding
        } else {
            padX = (maxOf(abs(bounds.left - previous.left), abs(bounds.right - previous.right)) * 2)
                .coerceAtMost(maxPadding)
            padY = (maxOf(abs(bounds.top - previous.top), abs(bounds.bottom - previous.bottom)) * 2)
                .coerceAtMost(maxPadding)
        }
        if (padX == 0 && padY == 0) return bounds
        return CardRect(bounds.left - padX, bounds.top - padY, bounds.right + padX, bounds.bottom + padY)
    }

    /** Launchers report cards beside the screen with their left and right swapped. */
    fun isOnScreen(bounds: CardRect, screen: CardRect): Boolean =
        !bounds.isEmpty && bounds.right > screen.left && bounds.left < screen.right &&
                bounds.bottom > screen.top && bounds.top < screen.bottom

    /** The smallest rectangle around all [parts]. */
    fun unionOf(parts: List<CardRect>): CardRect = CardRect(
        left = parts.minOf { it.left },
        top = parts.minOf { it.top },
        right = parts.maxOf { it.right },
        bottom = parts.maxOf { it.bottom }
    )

    /** Extends a cover cut off by the screen edge past it, so its rounded corners don't show there. */
    fun bleedOffScreen(bounds: CardRect, screen: CardRect, bleed: Int): CardRect = CardRect(
        left = if (bounds.left <= screen.left) bounds.left - bleed else bounds.left,
        top = if (bounds.top <= screen.top) bounds.top - bleed else bounds.top,
        right = if (bounds.right >= screen.right) bounds.right + bleed else bounds.right,
        bottom = if (bounds.bottom >= screen.bottom) bounds.bottom + bleed else bounds.bottom
    )
}
