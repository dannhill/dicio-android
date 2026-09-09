package org.stypox.dicio.accessibility

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import org.stypox.dicio.skills.pipepipe.PipePipeUiTargets

/**
 * Outcome of a UI automation request, so that the caller can tell the user what really happened
 * instead of silently assuming success.
 */
sealed interface AutomationResult {
    /** The requested element was found and clicked. */
    data object Success : AutomationResult

    /** PipePipe never came to the foreground, so there was nothing to drive. */
    data object AppNotForeground : AutomationResult

    /** PipePipe is in the foreground, but the feed screen could not be reached. */
    data object FeedNotReachable : AutomationResult

    /**
     * The screen was reached but the wanted element never showed up: [snapshot] describes what was
     * on screen instead, so that the selectors can be fixed without needing a connected device.
     */
    data class TargetNotFound(val snapshot: String) : AutomationResult
}

class DicioAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "DicioAccessibilityService connected")
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        Log.i(TAG, "DicioAccessibilityService destroyed")
    }

    override fun onInterrupt() {
        Log.w(TAG, "DicioAccessibilityService interrupted")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Event stream available for reactive triggers if needed
    }

    /**
     * Starts playback of the whole subscription feed, by driving PipePipe's UI: reaches the feed
     * screen ("What's New"), waits for the feed to finish loading (the play controls are
     * `invisible` until then, so they are not in the accessibility tree either) and clicks either
     * "Play all" or "Background" depending on [background].
     */
    suspend fun playSubscriptions(
        background: Boolean,
        timeoutMs: Long = PLAY_TIMEOUT_MS,
    ): AutomationResult {
        val targetId = if (background) {
            PipePipeUiTargets.PLAY_BACKGROUND_ID
        } else {
            PipePipeUiTargets.PLAY_ALL_ID
        }
        val targetLabels = if (background) {
            PipePipeUiTargets.PLAY_BACKGROUND_LABELS
        } else {
            PipePipeUiTargets.PLAY_ALL_LABELS
        }
        val deadline = System.currentTimeMillis() + timeoutMs

        if (!awaitPipePipe(deadline)) {
            Log.w(TAG, "PipePipe did not come to the foreground")
            return AutomationResult.AppNotForeground
        }
        if (!ensureFeedScreen(deadline, targetId, targetLabels)) {
            Log.w(TAG, "Could not reach the feed screen")
            return AutomationResult.FeedNotReachable
        }

        // the feed loads asynchronously: keep looking until the play controls become visible
        while (System.currentTimeMillis() < deadline) {
            val root = pipePipeRoot()
            if (root != null) {
                val target = findById(root, targetId) ?: findByLabels(root, targetLabels)
                if (target != null && performClick(target)) {
                    Log.i(TAG, "Clicked $targetId")
                    return AutomationResult.Success
                }
            }
            delay(POLL_MS)
        }

        val snapshot = dumpTree()
        Log.w(TAG, "Never found $targetId, screen was:\n$snapshot")
        return AutomationResult.TargetNotFound(snapshot)
    }

    /** Brings PipePipe to its subscriptions screen, i.e. the list of subscribed channels. */
    suspend fun openSubscriptions(timeoutMs: Long = NAVIGATION_TIMEOUT_MS): AutomationResult {
        val deadline = System.currentTimeMillis() + timeoutMs

        if (!awaitPipePipe(deadline)) {
            return AutomationResult.AppNotForeground
        }
        while (System.currentTimeMillis() < deadline) {
            val root = pipePipeRoot()
            if (root != null) {
                val tab = findByLabels(root, PipePipeUiTargets.SUBSCRIPTIONS_LABELS)
                if (tab != null && performClick(tab)) {
                    Log.i(TAG, "Switched to the subscriptions screen")
                    return AutomationResult.Success
                }
            }
            delay(POLL_MS)
        }
        return AutomationResult.TargetNotFound(dumpTree())
    }

    /**
     * Navigates to the feed screen, trying in order: the main page tab, the navigation drawer, the
     * "all channels" group inside the subscriptions screen, and finally the back button (PipePipe
     * may have been left on an unrelated screen, since its `MainActivity` is `singleTask`).
     */
    private suspend fun ensureFeedScreen(
        deadline: Long,
        targetId: String,
        targetLabels: List<String>,
    ): Boolean {
        var drawerTried = false
        var subscriptionsTried = false
        var backPresses = 0

        while (System.currentTimeMillis() < deadline) {
            val root = pipePipeRoot()
            if (root == null) {
                delay(POLL_MS)
                continue
            }

            // already there: either the feed marker or the play controls themselves are visible
            if (findById(root, PipePipeUiTargets.FEED_MARKER_ID) != null ||
                findById(root, targetId) != null ||
                findByLabels(root, targetLabels) != null
            ) {
                return true
            }

            // the feed labels match both the main page tab and the navigation drawer entry
            val feedEntry = findByLabels(root, PipePipeUiTargets.FEED_LABELS)
            if (feedEntry != null && performClick(feedEntry)) {
                delay(SETTLE_MS)
                continue
            }

            if (subscriptionsTried) {
                val allGroup = findByLabels(root, PipePipeUiTargets.ALL_GROUP_LABELS)
                if (allGroup != null && performClick(allGroup)) {
                    delay(SETTLE_MS)
                    continue
                }
            }

            if (!drawerTried) {
                drawerTried = true
                val drawer = findByLabels(root, PipePipeUiTargets.DRAWER_LABELS)
                    ?: findNode(root) { isImageButton(it) && it.isClickable }
                if (drawer != null && performClick(drawer)) {
                    delay(SETTLE_MS)
                    continue
                }
            }

            if (!subscriptionsTried) {
                subscriptionsTried = true
                val subscriptions = findByLabels(root, PipePipeUiTargets.SUBSCRIPTIONS_LABELS)
                if (subscriptions != null && performClick(subscriptions)) {
                    delay(SETTLE_MS)
                    continue
                }
            }

            if (backPresses < MAX_BACK_PRESSES) {
                backPresses++
                performGlobalAction(GLOBAL_ACTION_BACK)
                delay(SETTLE_MS)
                continue
            }

            delay(POLL_MS)
        }
        return false
    }

    /** Waits until PipePipe owns the window we can inspect, or until [deadline] expires. */
    private suspend fun awaitPipePipe(deadline: Long): Boolean {
        while (System.currentTimeMillis() < deadline) {
            if (pipePipeRoot() != null) {
                return true
            }
            delay(POLL_MS)
        }
        return false
    }

    /**
     * The root node of PipePipe's window. [rootInActiveWindow] is preferred, but right after
     * `startActivity` the active window may still be Dicio's own one, so the interactive windows
     * are scanned as well (allowed by `flagRetrieveInteractiveWindows`).
     */
    private fun pipePipeRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.packageName == PIPEPIPE_PACKAGE) {
            return active
        }
        return try {
            windows.firstOrNull { it.root?.packageName == PIPEPIPE_PACKAGE }?.root
        } catch (e: Exception) {
            Log.w(TAG, "Could not enumerate windows", e)
            null
        }
    }

    private fun findById(root: AccessibilityNodeInfo, idName: String): AccessibilityNodeInfo? =
        findNode(root) { PipePipeUiTargets.matchesViewId(it.viewIdResourceName, idName) }

    /**
     * Looks for [labels] one at a time, so that the more specific candidates always win over the
     * loose ones that are only there as a safety net.
     */
    private fun findByLabels(
        root: AccessibilityNodeInfo,
        labels: List<String>,
    ): AccessibilityNodeInfo? {
        for (label in labels) {
            val single = listOf(label)
            val node = findNode(root) {
                PipePipeUiTargets.matchesLabel(it.text, it.contentDescription, single)
            }
            if (node != null) {
                return node
            }
        }
        return null
    }

    private fun findNode(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            if (predicate(node)) {
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun isImageButton(node: AccessibilityNodeInfo): Boolean =
        node.className?.contains("ImageButton") == true

    private fun performClick(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        return false
    }

    /**
     * A human readable description of what is currently on PipePipe's screen, used to report a
     * failure to the user so that the selectors can be corrected from the shared report.
     */
    fun dumpTree(): String {
        val root = pipePipeRoot() ?: return "PipePipe non è in primo piano"
        val lines = mutableListOf<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES && lines.size < MAX_SNAPSHOT_LINES) {
            val node = queue.removeFirst()
            visited++
            val id = node.viewIdResourceName?.substringAfter(":id/")
            val text = node.text?.toString()?.takeIf { it.isNotBlank() }
            val description = node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            if (id != null || text != null || description != null) {
                lines.add(
                    buildString {
                        append(node.className?.toString()?.substringAfterLast('.') ?: "?")
                        if (id != null) append(" id=").append(id)
                        if (text != null) append(" text=\"").append(text.take(60)).append('"')
                        if (description != null) {
                            append(" desc=\"").append(description.take(60)).append('"')
                        }
                        if (node.isClickable) append(" clickable")
                    }
                )
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return lines.joinToString("\n")
    }

    companion object {
        private const val TAG = "DicioAccessibility"

        const val PIPEPIPE_PACKAGE = "InfinityLoop1309.NewPipeEnhanced"

        /**
         * A cold start of PipePipe plus the network round trip needed to load the subscription feed
         * routinely takes more than a handful of seconds, and the play controls only enter the
         * accessibility tree once the feed has items.
         */
        private const val PLAY_TIMEOUT_MS = 20_000L
        private const val NAVIGATION_TIMEOUT_MS = 10_000L
        private const val POLL_MS = 300L
        private const val SETTLE_MS = 700L
        private const val MAX_BACK_PRESSES = 2
        private const val MAX_NODES = 4000
        private const val MAX_SNAPSHOT_LINES = 60

        @JvmStatic
        var instance: DicioAccessibilityService? = null
            private set

        val isEnabled: Boolean
            get() = instance != null
    }
}
