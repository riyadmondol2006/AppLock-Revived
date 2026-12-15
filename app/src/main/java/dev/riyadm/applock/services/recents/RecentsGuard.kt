package dev.riyadm.applock.services.recents

import android.accessibilityservice.AccessibilityService
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import dev.riyadm.applock.core.systemlock.systemComponentLabel
import dev.riyadm.applock.core.utils.LogUtils
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Covers the previews of locked apps on the Recents screen (see [RecentsCards]).
 *
 * Nothing runs while Recents is closed: a launcher event triggers one cheap look at whether its
 * Recents view is visible. While it is, the cards are followed frame by frame so the covers stick
 * to them during scrolling, and everything is taken down the moment Recents goes away. All node
 * reads are binder calls into the launcher, so they happen on a thread of their own.
 *
 * @param packagesToHide locked apps that would ask for authentication if opened now
 */
internal class RecentsGuard(
    private val service: AccessibilityService,
    private val lockedPackages: () -> Set<String>,
    private val packagesToHide: () -> Set<String>,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cover = RecentsCover(service)

    private var thread: HandlerThread? = null

    @Volatile
    private var handler: Handler? = null

    @Volatile
    private var enabled = false

    /** Packages whose windows can be a Recents screen. */
    @Volatile
    private var hosts: Set<String> = emptySet()

    private class Covers(val cards: List<CardRect>, val blockedButtons: CardRect?)

    /** Latest covers for the main thread, or null for none; only the newest ones matter. */
    @Volatile
    private var pending: Covers? = null
    private val applyCovers = Runnable {
        // Switched off meanwhile: its own hide() may already have run.
        val covers = pending.takeIf { enabled }
        if (covers != null) cover.show(covers.cards, covers.blockedButtons) else cover.hide()
    }

    /**
     * What the launcher announces when Recents opens ("Recent apps" in its language), learned the
     * first time. It arrives before the cards do, so the cover's window can be ready for them.
     */
    @Volatile
    private var recentsTitle: String? = null

    @Volatile
    private var lastTitle: String? = null

    @Volatile
    private var lastTitleAt = 0L
    private val probePending = AtomicBoolean(false)

    // Worker thread only.
    private var lastProbeAt = 0L

    /** Root of the launcher's window, kept because asking for it again costs a round trip. */
    private var launcherRoot: AccessibilityNodeInfo? = null
    private var launcherPackage = ""
    private var launcherIds = LauncherIds()
    private var launcherRootAt = 0L

    /** Recents is open. [panel] is only set for launchers whose cards have to be searched for. */
    private var following = false
    private var panel: AccessibilityNodeInfo? = null
    private var misses = 0
    private var lastSeenAt = 0L
    private var hidden: Map<String, Set<String>> = emptyMap()
    private var hiddenLoadedAt = 0L
    private var lastBounds: Map<String, List<CardRect>> = emptyMap()
    private var lastMovedAt = 0L
    private var shown = false
    private var groupsOnScreen = false
    private var groupsCheckedAt = 0L
    private var actions: CardRect? = null
    private var actionsLoadedAt = 0L
    private val labels = HashMap<String, Set<String>>()

    private val probe = Runnable {
        probePending.set(false)
        guarded { lookForRecents(deep = deepProbe.getAndSet(false)) }
    }
    private val deepProbe = AtomicBoolean(false)
    private val lateProbe = Runnable {
        guarded {
            if (!following) lookForRecents(deep = false)
            // Not Recents after all: don't leave the prepared window behind.
            if (!following) publish(null)
        }
    }
    private val tick = Runnable { guarded(::follow) }

    /** Turns the guard on or off; main thread. */
    fun setEnabled(enable: Boolean) {
        if (enable == enabled) return
        enabled = enable
        if (enable) {
            val worker = HandlerThread("recents-guard", Process.THREAD_PRIORITY_DISPLAY).also { it.start() }
            thread = worker
            handler = Handler(worker.looper).also { it.post(::reset) }
            refreshLabels()
        } else {
            handler?.removeCallbacksAndMessages(null)
            handler = null
            thread?.quitSafely()
            thread = null
            probePending.set(false)
            mainHandler.post { cover.hide() }
        }
    }

    /** Locked apps or the language changed: load the names ahead of time, off the main thread. */
    fun refreshLabels() {
        recentsTitle = null
        handler?.post {
            labels.clear()
            hiddenLoadedAt = 0L
            lockedPackages().forEach { labels[it] = loadLabels(it) }
        }
    }

    /**
     * The launcher (or the system's Recents activity) reported a change; main thread.
     * [title] is the text of a new window or pane, [closedTitle] that of a pane that went away,
     * [recentsHosts] the packages that can show Recents.
     */
    fun onLauncherEvent(newWindow: Boolean, title: String?, closedTitle: String?, recentsHosts: Set<String>) {
        val worker = handler ?: return
        hosts = recentsHosts
        if (newWindow && !title.isNullOrBlank()) {
            lastTitle = title
            lastTitleAt = SystemClock.uptimeMillis()
            if (title == recentsTitle) cover.prepare()
        }
        if (closedTitle != null && closedTitle == recentsTitle) {
            worker.postAtFrontOfQueue { guarded(::stop) }
            return
        }
        if (newWindow) deepProbe.set(true)
        if (!probePending.compareAndSet(false, true)) return
        worker.post(probe)
        // The last event can arrive just before the cards become visible.
        worker.removeCallbacks(lateProbe)
        worker.postDelayed(lateProbe, LATE_PROBE_MS)
    }

    private fun lookForRecents(deep: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (following) {
            // Already following; a change while idle means movement, so look right away.
            handler?.removeCallbacks(tick)
            follow()
            return
        }
        if (!deep && now - lastProbeAt < PROBE_INTERVAL_MS) return
        lastProbeAt = now
        reloadHidden(now)
        if (hidden.isEmpty()) return
        var tree = quickstepCards(now, withGroups = deep)
        if (tree == null && (deep || now - launcherRootAt > ROOT_CACHE_MS)) {
            if (!findLauncherWindow(now)) return
            tree = quickstepCards(now, withGroups = deep)
            // Searching the window takes many round trips; only for launchers with a Recents of their own.
            if (tree == null && deep && launcherIds.cards.isEmpty()) {
                panel = findPanel()
                tree = panel?.let(::snapshotOf)
            }
        }
        if (tree == null) return
        LogUtils.d(TAG, "Recents opened in $launcherPackage")
        if (recentsTitle == null && now - lastTitleAt < TITLE_WINDOW_MS) recentsTitle = lastTitle
        following = true
        misses = 0
        lastMovedAt = now
        cover(tree, now)
    }

    private fun findLauncherWindow(now: Long): Boolean {
        for (window in service.windows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val root = window.root ?: continue
            val host = root.packageName?.toString() ?: continue
            if (host !in hosts) continue
            launcherRoot = root
            launcherRootAt = now
            if (host != launcherPackage) {
                launcherPackage = host
                launcherIds = readLauncherIds(host)
            }
            return true
        }
        launcherRoot = null
        return false
    }

    /** The card views this launcher has; each one is a round trip, so others aren't asked for. */
    private class LauncherIds(
        val cards: List<String> = emptyList(),
        val groupCards: List<String> = emptyList(),
        val hasSecondPreview: Boolean = false,
    )

    private fun readLauncherIds(launcher: String): LauncherIds = try {
        val resources = service.packageManager.getResourcesForApplication(launcher)
        fun exists(id: String) = resources.getIdentifier(id, "id", launcher) != 0
        LauncherIds(
            cards = RecentsCards.QUICKSTEP_CARD_IDS.filter(::exists),
            groupCards = RecentsCards.QUICKSTEP_GROUP_CARD_IDS.filter(::exists),
            hasSecondPreview = exists(RecentsCards.QUICKSTEP_SECOND_PREVIEW_ID)
        )
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the view names of $launcher", e)
        LauncherIds()
    }

    /**
     * The visible cards of a Quickstep launcher, or null when Recents isn't open. Asking by id is
     * one round trip for all cards, always answers with current positions, and works even when the
     * launcher hides them from its tree (it does while one of its tips is shown).
     */
    private fun quickstepCards(now: Long, withGroups: Boolean): RecentsNode? {
        val cards = launcherIds.cards.flatMapTo(ArrayList(), ::visibleById)
        if (withGroups && launcherIds.groupCards.isNotEmpty() &&
            (cards.isEmpty() || groupsOnScreen || now - groupsCheckedAt >= GROUPS_CHECK_MS)
        ) {
            val groups = launcherIds.groupCards.flatMap(::visibleById)
            groupsCheckedAt = now
            groupsOnScreen = groups.isNotEmpty()
            cards += groups
        }
        if (cards.isEmpty()) return null
        return RecentsNode(
            id = RecentsCards.QUICKSTEP_PANEL_ID, text = null, description = null, bounds = screenRect(),
            children = cards.map {
                RecentsNode(it.entryName(), it.text?.toString(), it.contentDescription?.toString(), it.screenBounds())
            }
        )
    }

    private fun visibleById(id: String): List<AccessibilityNodeInfo> =
        launcherRoot?.findAccessibilityNodeInfosByViewId("$launcherPackage:id/$id").orEmpty()
            .filter { it.isVisibleToUser }

    private fun findPanel(): AccessibilityNodeInfo? =
        visibleById(RecentsCards.QUICKSTEP_PANEL_ID).firstOrNull() ?: launcherRoot?.let(::findPanelByWalking)

    /** Launchers with their own Recents screen: look for a visible view that is named after it. */
    private fun findPanelByWalking(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var budget = MAX_NODES
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && budget-- > 0) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue
            if (RecentsCards.isPanelId(node.entryName()) && node.childCount > 0) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
        return null
    }

    /** One look at the cards; schedules the next one for as long as Recents is open. */
    private fun follow() {
        if (!following) return
        val startedAt = SystemClock.uptimeMillis()
        val searched = panel
        val tree = when {
            searched == null -> quickstepCards(startedAt, withGroups = true)
            searched.refresh() && searched.isVisibleToUser -> snapshotOf(searched)
            else -> null
        }
        if (tree == null) {
            // A launcher busy with a layout can come back empty once or twice while Recents is open.
            val closed = ++misses >= MAX_MISSES && startedAt - lastSeenAt >= CLOSED_AFTER_MS
            if (closed) stop() else handler?.postDelayed(tick, FRAME_MS)
            return
        }
        misses = 0
        reloadHidden(startedAt)
        cover(tree, startedAt)
    }

    private fun cover(tree: RecentsNode, startedAt: Long) {
        lastSeenAt = SystemClock.uptimeMillis()
        val screen = screenRect()
        var cards = RecentsCards.find(tree, screen, hidden)
        // Cover whole cards at first: where exactly the pictures are takes another round trip.
        if (cards.isNotEmpty() && !shown) {
            shown = true
            publish(Covers(cards.map { it.bounds }, null))
        }
        val pairs = secondPreviews(startedAt)
        if (cards.isNotEmpty() || pairs.isNotEmpty()) {
            val previews = visibleById(RecentsCards.QUICKSTEP_PREVIEW_ID).map { it.screenBounds() }
            cards = RecentsCards.find(tree, screen, hidden, previews, pairs)
        }
        val density = service.resources.displayMetrics.density
        val byPackage = cards.groupBy({ it.packageName }, { it.bounds })
        val covers = byPackage.flatMap { (pkg, bounds) ->
            val previous = lastBounds[pkg]
            bounds.mapIndexed { index, rect ->
                val padded = RecentsCards.padForMotion(
                    rect, previous?.getOrNull(index),
                    firstPadding = (FIRST_PADDING_DP * density).toInt(),
                    maxPadding = (MAX_PADDING_DP * density).toInt()
                )
                RecentsCards.bleedOffScreen(padded, screen, (BLEED_DP * density).toInt())
            }
        }
        if (byPackage != lastBounds) lastMovedAt = startedAt
        lastBounds = byPackage

        // The launcher's buttons act on the card in the middle of the screen.
        val centred = cards.any { it.bounds.contains(screen.width / 2, screen.height / 2) }
        if (covers.isNotEmpty() || shown) {
            shown = covers.isNotEmpty()
            publish(Covers(covers, if (centred) actions else null))
            if (centred) {
                val buttons = actionButtons(startedAt)
                if (buttons != null) publish(Covers(covers, buttons))
            }
        }

        val interval = if (startedAt - lastMovedAt < SETTLE_MS) FRAME_MS else IDLE_FRAME_MS
        val spent = SystemClock.uptimeMillis() - startedAt
        handler?.postDelayed(tick, (interval - spent).coerceAtLeast(MIN_GAP_MS))
    }

    private fun stop() {
        if (following) LogUtils.d(TAG, "Recents closed")
        handler?.removeCallbacks(tick)
        publish(null)
        reset()
    }

    private fun reset() {
        following = false
        panel = null
        misses = 0
        lastBounds = emptyMap()
        groupsOnScreen = false
        groupsCheckedAt = 0L
        actions = null
        actionsLoadedAt = 0L
        shown = false
    }

    private fun publish(covers: Covers?) {
        pending = covers
        mainHandler.removeCallbacks(applyCovers)
        mainHandler.postAtFrontOfQueue(applyCovers)
    }

    /** Where the launcher's "Screenshot" / "Select" buttons are, if it has them. */
    private fun actionButtons(now: Long): CardRect? {
        if (now - actionsLoadedAt < ACTIONS_CACHE_MS) return actions
        actionsLoadedAt = now
        actions = visibleById(RecentsCards.QUICKSTEP_ACTIONS_ID).firstOrNull()
            ?.let { node ->
                // The row itself reaches down to the gesture bar; only take its buttons.
                val row = (0 until node.childCount).mapNotNull(node::getChild).firstOrNull { it.isVisibleToUser }
                (row ?: node).screenBounds()
            }
        return actions
    }

    private fun reloadHidden(now: Long) {
        if (hiddenLoadedAt != 0L && now - hiddenLoadedAt < HIDDEN_CACHE_MS) return
        hiddenLoadedAt = now
        hidden = packagesToHide().associateWith { labels.getOrPut(it) { loadLabels(it) } }
            .filterValues { it.isNotEmpty() }
    }

    private fun snapshotOf(root: AccessibilityNodeInfo): RecentsNode {
        var budget = MAX_NODES
        fun copy(node: AccessibilityNodeInfo, depth: Int): RecentsNode {
            val children = ArrayList<RecentsNode>()
            if (depth < MAX_DEPTH) {
                for (i in 0 until node.childCount) {
                    if (budget-- <= 0) break
                    val child = node.getChild(i) ?: continue
                    // Cached nodes keep their old position until an event arrives; ask again.
                    if (!child.refresh() || !child.isVisibleToUser) continue
                    children.add(copy(child, depth + 1))
                }
            }
            return RecentsNode(
                id = node.entryName(),
                text = node.text?.toString(),
                description = node.contentDescription?.toString(),
                bounds = node.screenBounds(),
                children = children
            )
        }
        return copy(root, 0)
    }

    /** Split-screen pairs are rare, so their absence is only re-checked now and then. */
    private fun secondPreviews(now: Long): List<CardRect> {
        if (hidden.isEmpty() || panel != null || !launcherIds.hasSecondPreview) return emptyList()
        if (!groupsOnScreen && now - groupsCheckedAt < GROUPS_CHECK_MS) return emptyList()
        groupsCheckedAt = now
        val found = visibleById(RecentsCards.QUICKSTEP_SECOND_PREVIEW_ID).map { it.screenBounds() }
        groupsOnScreen = found.isNotEmpty()
        return found
    }

    private fun AccessibilityNodeInfo.entryName(): String? = viewIdResourceName?.substringAfterLast('/')

    private fun AccessibilityNodeInfo.screenBounds(): CardRect {
        val rect = Rect().also(::getBoundsInScreen)
        return CardRect(rect.left, rect.top, rect.right, rect.bottom)
    }

    private fun screenRect(): CardRect {
        val metrics = service.resources.displayMetrics
        return CardRect(0, 0, metrics.widthPixels, metrics.heightPixels)
    }

    /**
     * Every name the launcher may show for [packageName]. The launcher uses the system language,
     * while this app can be set to another one, so the name is read in both.
     */
    private fun loadLabels(packageName: String): Set<String> {
        val names = LinkedHashSet<String>()
        service.systemComponentLabel(packageName)?.let(names::add)
        try {
            val pm = service.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            names += info.loadLabel(pm).toString()
            names += systemLanguageLabels(info)
            val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
            pm.queryIntentActivities(launch, 0).forEach { names += it.loadLabel(pm).toString() }
        } catch (_: Exception) {
            // Not installed, or a pseudo package that only has the name above.
        }
        return names.filterTo(LinkedHashSet()) { it.isNotBlank() && it != packageName }
    }

    private fun systemLanguageLabels(info: ApplicationInfo): Set<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || info.labelRes == 0) return emptySet()
        val systemLocales = service.getSystemService(LocaleManager::class.java)?.systemLocales ?: return emptySet()
        if (systemLocales.isEmpty || systemLocales == service.resources.configuration.locales) return emptySet()
        val config = Configuration(service.resources.configuration).apply { setLocales(systemLocales) }
        return try {
            val context: Context = service.createPackageContext(info.packageName, 0).createConfigurationContext(config)
            setOf(context.getString(info.labelRes))
        } catch (_: Exception) {
            emptySet()
        }
    }

    private inline fun guarded(block: () -> Unit) {
        if (!enabled) return
        try {
            block()
        } catch (e: Exception) {
            Log.w(TAG, "Recents check failed", e)
            stop()
        }
    }

    private companion object {
        const val TAG = "RecentsGuard"
        const val PROBE_INTERVAL_MS = 40L
        const val LATE_PROBE_MS = 120L
        const val ROOT_CACHE_MS = 2_000L
        const val FRAME_MS = 16L
        const val IDLE_FRAME_MS = 32L
        const val MIN_GAP_MS = 2L
        const val SETTLE_MS = 5_000L
        const val TITLE_WINDOW_MS = 1_000L
        const val HIDDEN_CACHE_MS = 250L
        const val ACTIONS_CACHE_MS = 250L
        const val GROUPS_CHECK_MS = 60L
        const val MAX_MISSES = 2
        const val CLOSED_AFTER_MS = 100L
        const val MAX_NODES = 120
        const val MAX_DEPTH = 8
        const val FIRST_PADDING_DP = 24f
        const val MAX_PADDING_DP = 120f
        const val BLEED_DP = 32f
    }
}
