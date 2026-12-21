package org.stypox.dicio.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.stypox.dicio.skills.pipepipe.PipePipeUiTargets
import kotlin.coroutines.resume

/**
 * Outcome of a UI automation request, so that the caller can tell the user what really happened
 * instead of silently assuming success.
 */
sealed interface AutomationResult {
    /** The requested element was found and clicked. */
    data object Success : AutomationResult

    /** Target app never came to the foreground, so there was nothing to drive. */
    data object AppNotForeground : AutomationResult

    /** Target app is in the foreground, but the requested screen could not be reached. */
    data object FeedNotReachable : AutomationResult

    /** Action blocked by [AccessibilitySafetyPolicy] (password manager, banking, destructive op). */
    data class BlockedBySafetyPolicy(val reason: String) : AutomationResult

    /**
     * The screen was reached but the wanted element never showed up: [snapshot] describes what was
     * on screen instead, so that the selectors can be fixed without needing a connected device.
     */
    data class TargetNotFound(val snapshot: String) : AutomationResult

    /** [count] results were queued (with the first playing if started by `playSearchResults`). */
    data class QueueStarted(val count: Int) : AutomationResult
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

    // -------------------------------------------------------------------------
    // PipePipe automation
    // -------------------------------------------------------------------------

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

    suspend fun refreshSubscriptions(timeoutMs: Long = NAVIGATION_TIMEOUT_MS): AutomationResult {
        val deadline = System.currentTimeMillis() + timeoutMs

        if (!awaitPipePipe(deadline)) {
            return AutomationResult.AppNotForeground
        }
        if (!ensureFeedScreen(deadline)) {
            return AutomationResult.FeedNotReachable
        }

        while (System.currentTimeMillis() < deadline) {
            val root = pipePipeRoot()
            if (root != null) {
                val header = findById(root, PipePipeUiTargets.FEED_MARKER_ID)
                if (header != null && performClick(header)) {
                    Log.i(TAG, "Triggered a subscription feed reload")
                    return AutomationResult.Success
                }
                if (findById(root, PipePipeUiTargets.LOADING_ID) != null) {
                    Log.i(TAG, "A subscription feed reload was already running")
                    return AutomationResult.Success
                }
            }
            delay(POLL_MS)
        }
        return AutomationResult.TargetNotFound(dumpTree())
    }

    suspend fun playSearchResults(
        count: Int,
        timeoutMs: Long = SEARCH_TIMEOUT_MS,
    ): AutomationResult = processSearchResults(count, playFirst = true, timeoutMs = timeoutMs)

    /** Appends the first [count] search video results to PipePipe's queue without interrupting playback. */
    suspend fun enqueueSearchResults(
        count: Int,
        timeoutMs: Long = SEARCH_TIMEOUT_MS,
    ): AutomationResult = processSearchResults(count, playFirst = false, timeoutMs = timeoutMs)

    private suspend fun processSearchResults(
        count: Int,
        playFirst: Boolean,
        timeoutMs: Long,
    ): AutomationResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        if (!awaitPipePipe(deadline)) {
            return AutomationResult.AppNotForeground
        }

        val processed = mutableSetOf<String>()
        val attempted = mutableSetOf<String>()
        var scrolls = 0

        while (System.currentTimeMillis() < deadline && processed.size < count) {
            val root = pipePipeRoot()
            if (root == null) {
                delay(POLL_MS)
                continue
            }

            val rows = findAllById(root, PipePipeUiTargets.STREAM_TITLE_ID).sortedBy { top(it) }
            val next = rows.firstOrNull { row ->
                val title = titleOf(row)
                title.isNotEmpty() && title !in attempted
            }

            if (next != null) {
                val title = titleOf(next)
                attempted.add(title)
                val shouldStartPlayback = playFirst && processed.isEmpty()
                if (chooseFromItemMenu(next, startPlayback = shouldStartPlayback, deadline)) {
                    processed.add(title)
                    Log.i(TAG, "Processed search result (start=$shouldStartPlayback): $title")
                }
                delay(SETTLE_MS)
                continue
            }

            if (rows.isEmpty()) {
                delay(POLL_MS)
                continue
            }
            if (scrolls >= MAX_SCROLLS) break
            val list = findById(root, PipePipeUiTargets.ITEMS_LIST_ID) ?: break
            if (!list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) break
            scrolls++
            delay(SETTLE_MS)
        }

        if (processed.isEmpty()) {
            val snapshot = dumpTree()
            Log.w(TAG, "No video result could be processed, screen was:\n$snapshot")
            return AutomationResult.TargetNotFound(snapshot)
        }
        return AutomationResult.QueueStarted(processed.size)
    }

    private suspend fun chooseFromItemMenu(
        row: AccessibilityNodeInfo,
        startPlayback: Boolean,
        deadline: Long,
    ): Boolean {
        if (!performLongClick(row)) return false
        val labels = if (startPlayback) {
            PipePipeUiTargets.PLAY_BACKGROUND_ENTRY_LABELS
        } else {
            PipePipeUiTargets.ENQUEUE_ENTRY_LABELS
        }
        val dialogDeadline = minOf(deadline, System.currentTimeMillis() + DIALOG_TIMEOUT_MS)
        while (System.currentTimeMillis() < dialogDeadline) {
            val root = pipePipeRoot()
            val entry = root?.let { findByExactLabels(it, labels) }
            if (entry != null && performClick(entry)) return true
            delay(POLL_MS)
        }
        performGlobalAction(GLOBAL_ACTION_BACK)
        delay(SETTLE_MS)
        return false
    }

    private suspend fun ensureFeedScreen(
        deadline: Long,
        targetId: String? = null,
        targetLabels: List<String> = emptyList(),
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
            if (findById(root, PipePipeUiTargets.FEED_MARKER_ID) != null ||
                (targetId != null && findById(root, targetId) != null) ||
                findByLabels(root, targetLabels) != null
            ) {
                return true
            }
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

    // -------------------------------------------------------------------------
    // FluffyChat & ChatGPT automation
    // -------------------------------------------------------------------------

    suspend fun playFluffyChatVoiceMessage(
        contactQuery: String?,
        openedViaNotification: Boolean,
        timeoutMs: Long = NAVIGATION_TIMEOUT_MS,
    ): AutomationResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        if (!awaitPackage(deadline) { FluffyChatUiTargets.isFluffyChatPackage(it) }) {
            return AutomationResult.AppNotForeground
        }

        // If launched fresh (not via notification deep-link) and a sender/room was requested, open it
        if (!openedViaNotification && !contactQuery.isNullOrBlank()) {
            delay(SETTLE_MS)
            val root = activeAppRoot()
            if (root != null) {
                val (_, descriptors) = snapshotNodes(root)
                val chatTarget = FluffyChatUiTargets.findChatRowCandidate(descriptors, contactQuery)
                if (chatTarget != null) {
                    clickDescriptorWithFallback(root, chatTarget)
                    delay(SETTLE_MS * 2)
                }
            }
        }

        while (System.currentTimeMillis() < deadline) {
            val root = activeAppRoot()
            if (root != null && FluffyChatUiTargets.isFluffyChatPackage(root.packageName?.toString())) {
                val (nodes, descriptors) = snapshotNodes(root)
                val target = FluffyChatUiTargets.selectLatestVoicePlayCandidate(descriptors)
                if (target != null) {
                    val node = nodes.getOrNull(target.index)
                    if (clickNodeOrGesture(node, target)) {
                        Log.i(TAG, "Clicked FluffyChat voice message play target: ${target.label}")
                        return AutomationResult.Success
                    }
                }
            }
            delay(POLL_MS)
        }
        return AutomationResult.TargetNotFound(dumpAnyActiveTree())
    }

    suspend fun triggerChatGptVoiceMode(timeoutMs: Long = NAVIGATION_TIMEOUT_MS): AutomationResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        if (!awaitPackage(deadline) { it == ChatGptUiTargets.PACKAGE_NAME }) {
            return AutomationResult.AppNotForeground
        }

        while (System.currentTimeMillis() < deadline) {
            val root = activeAppRoot()
            if (root != null && root.packageName?.toString() == ChatGptUiTargets.PACKAGE_NAME) {
                val (nodes, descriptors) = snapshotNodes(root)
                val target = ChatGptUiTargets.selectVoiceButtonCandidate(descriptors)
                if (target != null) {
                    val node = nodes.getOrNull(target.index)
                    if (clickNodeOrGesture(node, target)) {
                        Log.i(TAG, "Triggered ChatGPT voice mode button")
                        return AutomationResult.Success
                    }
                }
            }
            delay(POLL_MS)
        }
        return AutomationResult.TargetNotFound(dumpAnyActiveTree())
    }

    // -------------------------------------------------------------------------
    // Universal / non-intended app controls & Kev Pilot support
    // -------------------------------------------------------------------------

    fun getActiveForegroundPackage(): String? = activeAppRoot()?.packageName?.toString()

    suspend fun clickElementByText(query: String): AutomationResult {
        val root = activeAppRoot() ?: return AutomationResult.AppNotForeground
        val pkg = root.packageName?.toString()
        if (AccessibilitySafetyPolicy.isPackageBlocked(pkg)) {
            return AutomationResult.BlockedBySafetyPolicy("App protetta")
        }
        val (nodes, descriptors) = snapshotNodes(root)
        val match = GenericScreenTargets.findBestClickableByLabel(descriptors, query, pkg)
            ?: return AutomationResult.TargetNotFound(dumpAnyActiveTree())
        if (AccessibilitySafetyPolicy.isActionBlocked(match.label)) {
            return AutomationResult.BlockedBySafetyPolicy("Azione sensibile bloccata")
        }
        val node = nodes.getOrNull(match.index)
        return if (clickNodeOrGesture(node, match)) {
            AutomationResult.Success
        } else {
            AutomationResult.TargetNotFound(dumpAnyActiveTree())
        }
    }

    fun scrollActiveApp(forward: Boolean): AutomationResult {
        val root = activeAppRoot() ?: return AutomationResult.AppNotForeground
        val pkg = root.packageName?.toString()
        if (AccessibilitySafetyPolicy.isPackageBlocked(pkg)) {
            return AutomationResult.BlockedBySafetyPolicy("App protetta")
        }
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val scrollable = findNode(root) { it.isScrollable && !it.isPassword }
            ?: return AutomationResult.TargetNotFound(dumpAnyActiveTree())
        return if (scrollable.performAction(action)) {
            AutomationResult.Success
        } else {
            AutomationResult.TargetNotFound(dumpAnyActiveTree())
        }
    }

    fun performNavigationAction(globalAction: Int): Boolean = performGlobalAction(globalAction)

    fun inputTextIntoFocusedField(text: String): AutomationResult {
        val root = activeAppRoot() ?: return AutomationResult.AppNotForeground
        val pkg = root.packageName?.toString()
        if (AccessibilitySafetyPolicy.isPackageBlocked(pkg)) {
            return AutomationResult.BlockedBySafetyPolicy("App protetta")
        }
        val target = findNode(root) { it.isFocused && it.isEditable }
            ?: findNode(root) { it.isEditable }
            ?: return AutomationResult.TargetNotFound(dumpAnyActiveTree())
        if (target.isPassword) {
            return AutomationResult.BlockedBySafetyPolicy("Campo password ignorato")
        }
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            AutomationResult.Success
        } else {
            AutomationResult.TargetNotFound(dumpAnyActiveTree())
        }
    }

    fun readActiveScreenSummary(maxChars: Int = 320): String? {
        val root = activeAppRoot() ?: return null
        val pkg = root.packageName?.toString()
        if (AccessibilitySafetyPolicy.isPackageBlocked(pkg)) return null
        val (_, descriptors) = snapshotNodes(root)
        return GenericScreenTargets.extractScreenSummary(descriptors, pkg, maxChars)
            .takeIf { it.isNotBlank() }
    }

    fun capturePilotSnapshot(): PilotSnapshot? {
        val root = activeAppRoot() ?: return null
        val pkg = root.packageName?.toString() ?: return null
        if (AccessibilitySafetyPolicy.isPackageBlocked(pkg)) return null
        val (_, descriptors) = snapshotNodes(root)
        return GenericScreenTargets.extractPilotCandidates(descriptors, pkg)
    }

    suspend fun executePilotCandidate(candidate: PilotCandidate, expectedSignature: String): Boolean {
        val now = capturePilotSnapshot() ?: return false
        if (now.screenSignature() != expectedSignature) {
            Log.w(TAG, "Pilot aborted step: screen changed before execution")
            return false
        }
        val verified = now.find(candidate.key) ?: return false
        if (verified.signature() != candidate.signature()) return false
        if (AccessibilitySafetyPolicy.isActionBlocked(verified.title)) return false

        return when (verified.type) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "click" -> {
                val root = activeAppRoot() ?: return false
                val (nodes, descriptors) = snapshotNodes(root)
                val desc = descriptors.firstOrNull { it.boundsKey == verified.boundsKey && it.isClickable }
                    ?: return false
                clickNodeOrGesture(nodes.getOrNull(desc.index), desc)
            }
            "scroll" -> {
                val root = activeAppRoot() ?: return false
                val (nodes, descriptors) = snapshotNodes(root)
                val desc = descriptors.firstOrNull { it.boundsKey == verified.boundsKey && it.isScrollable }
                    ?: return false
                nodes.getOrNull(desc.index)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) == true
            }
            else -> false
        }
    }

    // -------------------------------------------------------------------------
    // Z-order multi-window resolution, traversal guard, gesture fallback & dumps
    // -------------------------------------------------------------------------

    /**
     * Resolves the top-most interactive application window root (inspired by
     * `droidrun/mobilerun-portal`'s `AccessibilityRootResolver`), skipping SystemUI/IME overlays
     * and ignoring Dicio's own accessibility overlay.
     */
    private fun activeAppRoot(): AccessibilityNodeInfo? {
        val sortedWindows = try {
            windows
                ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.sortedByDescending { it.layer }
                .orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "Could not enumerate windows", e)
            emptyList()
        }
        for (window in sortedWindows) {
            val root = window.root ?: continue
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg.isNotEmpty() && pkg != "com.android.systemui") {
                return root
            }
        }
        val active = rootInActiveWindow ?: return null
        val pkg = active.packageName?.toString().orEmpty()
        return if (pkg.isNotEmpty() && pkg != "com.android.systemui") active else null
    }

    private fun pipePipeRoot(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.packageName == PIPEPIPE_PACKAGE) return active
        return try {
            windows
                ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.sortedByDescending { it.layer }
                ?.firstOrNull { it.root?.packageName == PIPEPIPE_PACKAGE }
                ?.root
        } catch (e: Exception) {
            Log.w(TAG, "Could not enumerate windows", e)
            null
        }
    }

    private suspend fun awaitPipePipe(deadline: Long): Boolean =
        awaitPackage(deadline) { it == PIPEPIPE_PACKAGE }

    private suspend fun awaitPackage(
        deadline: Long,
        predicate: (String?) -> Boolean,
    ): Boolean {
        while (System.currentTimeMillis() < deadline) {
            val activePkg = activeAppRoot()?.packageName?.toString()
            if (predicate(activePkg)) return true
            val foundInWindows = try {
                windows?.any { predicate(it.root?.packageName?.toString()) } == true
            } catch (_: Throwable) {
                false
            }
            if (foundInWindows) return true
            delay(POLL_MS)
        }
        return false
    }

    private fun snapshotNodes(root: AccessibilityNodeInfo): Pair<List<AccessibilityNodeInfo>, List<UiNodeDescriptor>> {
        val nodes = ArrayList<AccessibilityNodeInfo>()
        val descriptors = ArrayList<UiNodeDescriptor>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        val rect = Rect()

        while (queue.isNotEmpty() && nodes.size < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH) continue
            val isPassword = node.isPassword
            if (node.isVisibleToUser) {
                node.getBoundsInScreen(rect)
                val idx = nodes.size
                nodes.add(node)
                descriptors.add(
                    UiNodeDescriptor(
                        index = idx,
                        className = node.className?.toString().orEmpty(),
                        viewId = node.viewIdResourceName,
                        text = if (isPassword) "" else node.text?.toString().orEmpty(),
                        contentDescription = if (isPassword) "" else node.contentDescription?.toString().orEmpty(),
                        isClickable = node.isClickable,
                        isScrollable = node.isScrollable,
                        isPassword = isPassword,
                        isEditable = node.isEditable,
                        left = rect.left,
                        top = rect.top,
                        right = rect.right,
                        bottom = rect.bottom,
                    )
                )
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it to (depth + 1)) }
            }
        }
        return nodes to descriptors
    }

    private suspend fun clickDescriptorWithFallback(
        root: AccessibilityNodeInfo,
        descriptor: UiNodeDescriptor,
    ): Boolean {
        val (nodes, _) = snapshotNodes(root)
        return clickNodeOrGesture(nodes.getOrNull(descriptor.index), descriptor)
    }

    private suspend fun clickNodeOrGesture(
        node: AccessibilityNodeInfo?,
        descriptor: UiNodeDescriptor,
    ): Boolean {
        if (node != null && performClick(node)) {
            return true
        }
        return tapCoordinates(descriptor.centerX.toFloat(), descriptor.centerY.toFloat())
    }

    /** Fallback gesture tap for Flutter `InkWell` / custom Compose widgets ignoring `ACTION_CLICK`. */
    private suspend fun tapCoordinates(x: Float, y: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || x < 0f || y < 0f) return false
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return withTimeoutOrNull(1_200L) {
            suspendCancellableCoroutine { cont ->
                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null,
                )
                if (!dispatched && cont.isActive) cont.resume(false)
            }
        } ?: false
    }

    private fun findById(root: AccessibilityNodeInfo, idName: String): AccessibilityNodeInfo? =
        findNode(root) { PipePipeUiTargets.matchesViewId(it.viewIdResourceName, idName) }

    private fun findByLabels(
        root: AccessibilityNodeInfo,
        labels: List<String>,
    ): AccessibilityNodeInfo? {
        for (label in labels) {
            val single = listOf(label)
            val node = findNode(root) {
                PipePipeUiTargets.matchesLabel(it.text, it.contentDescription, single)
            }
            if (node != null) return node
        }
        return null
    }

    private fun findByExactLabels(
        root: AccessibilityNodeInfo,
        labels: List<String>,
    ): AccessibilityNodeInfo? = findNode(root) {
        PipePipeUiTargets.matchesExactLabel(it.text, it.contentDescription, labels)
    }

    private fun findAllById(root: AccessibilityNodeInfo, idName: String): List<AccessibilityNodeInfo> {
        val found = mutableListOf<AccessibilityNodeInfo>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH) continue
            visited++
            if (PipePipeUiTargets.matchesViewId(node.viewIdResourceName, idName)) {
                found.add(node)
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it to (depth + 1)) }
            }
        }
        return found
    }

    private fun top(node: AccessibilityNodeInfo): Int {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        return bounds.top
    }

    private fun titleOf(node: AccessibilityNodeInfo): String = node.text?.toString()?.trim().orEmpty()

    private fun findNode(
        root: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH) continue
            visited++
            if (predicate(node)) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it to (depth + 1)) }
            }
        }
        return null
    }

    private fun isImageButton(node: AccessibilityNodeInfo): Boolean =
        node.className?.contains("ImageButton") == true

    private fun performLongClick(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 12) {
            if (current.isLongClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
            }
            current = current.parent
            hops++
        }
        return false
    }

    private fun performClick(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 12) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            hops++
        }
        return false
    }

    /** PipePipe diagnostic dump (kept for existing callers). */
    fun dumpTree(): String {
        val root = pipePipeRoot() ?: return "PipePipe non è in primo piano"
        return formatTree(root)
    }

    /** Universal diagnostic dump for ANY non-blocked foreground app (password fields masked). */
    fun dumpAnyActiveTree(): String {
        val root = activeAppRoot() ?: return "Nessuna app attiva ispezionabile"
        val pkg = root.packageName?.toString().orEmpty()
        if (AccessibilitySafetyPolicy.isPackageBlocked(pkg)) {
            return "App protetta ($pkg): ispezione bloccata dalla policy di sicurezza"
        }
        return "App: $pkg\n" + formatTree(root)
    }

    private fun formatTree(root: AccessibilityNodeInfo): String {
        val lines = mutableListOf<String>()
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        val rect = Rect()
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES && lines.size < MAX_SNAPSHOT_LINES) {
            val (node, depth) = queue.removeFirst()
            if (depth > MAX_DEPTH) continue
            visited++
            val id = node.viewIdResourceName?.substringAfter(":id/")
            val text = if (node.isPassword) "[campo protetto]" else node.text?.toString()?.takeIf { it.isNotBlank() }
            val description = if (node.isPassword) null else node.contentDescription?.toString()?.takeIf { it.isNotBlank() }
            if (id != null || text != null || description != null || node.isClickable || node.isScrollable) {
                node.getBoundsInScreen(rect)
                lines.add(
                    buildString {
                        append(node.className?.toString()?.substringAfterLast('.') ?: "?")
                        if (id != null) append(" id=").append(id)
                        if (text != null) append(" text=\"").append(text.take(60)).append('"')
                        if (description != null) append(" desc=\"").append(description.take(60)).append('"')
                        append(" ").append(rect.toShortString())
                        if (node.isClickable) append(" clickable")
                        if (node.isScrollable) append(" scrollable")
                    }
                )
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it to (depth + 1)) }
            }
        }
        return lines.joinToString("\n")
    }

    companion object {
        private const val TAG = "DicioAccessibility"

        const val PIPEPIPE_PACKAGE = "InfinityLoop1309.NewPipeEnhanced"

        private const val PLAY_TIMEOUT_MS = 20_000L
        private const val NAVIGATION_TIMEOUT_MS = 10_000L
        private const val SEARCH_TIMEOUT_MS = 30_000L
        private const val DIALOG_TIMEOUT_MS = 4_000L
        private const val POLL_MS = 300L
        private const val SETTLE_MS = 700L
        private const val MAX_BACK_PRESSES = 2
        private const val MAX_SCROLLS = 6
        private const val MAX_DEPTH = 24
        private const val MAX_NODES = 4000
        private const val MAX_SNAPSHOT_LINES = 80

        @JvmStatic
        var instance: DicioAccessibilityService? = null
            private set

        val isEnabled: Boolean
            get() = instance != null
    }
}
