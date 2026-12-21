package org.stypox.dicio.accessibility

import org.stypox.dicio.io.adaptive.ItalianPhoneticMatcher

/**
 * Android-free representation of a visible accessibility node so FluffyChat, ChatGPT, generic
 * screen targeting, and Kev pilot candidate extraction can all be rigorously unit tested.
 */
data class UiNodeDescriptor(
    val index: Int,
    val className: String,
    val viewId: String?,
    val text: String,
    val contentDescription: String,
    val isClickable: Boolean,
    val isScrollable: Boolean,
    val isPassword: Boolean,
    val isEditable: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val label: String
        get() = contentDescription.ifBlank { text }.trim()

    val centerY: Int
        get() = (top + bottom) / 2

    val centerX: Int
        get() = (left + right) / 2

    val width: Int
        get() = (right - left).coerceAtLeast(0)

    val height: Int
        get() = (bottom - top).coerceAtLeast(0)

    val boundsKey: String
        get() = "[$left,$top][$right,$bottom]"
}

data class PilotCandidate(
    val key: String,
    val title: String,
    val type: String, // "click", "scroll", "back", "finish"
    val nodeIndex: Int? = null,
    val boundsKey: String = "",
) {
    fun signature(): String = "$key:$title:$boundsKey"
}

data class PilotSnapshot(
    val packageName: String,
    val candidates: List<PilotCandidate>,
) {
    fun screenSignature(): String = candidates.joinToString("|") { it.signature() }

    fun find(key: String): PilotCandidate? = candidates.firstOrNull { it.key == key }
}

/**
 * Heuristics derived directly from `krille-chan/fluffychat`'s `lib/pages/chat/events/audio_player.dart`:
 * - each voice message row has a `Slider` (`SeekBar` in Android accessibility) plus a `mm:ss`
 *   duration/position `Text` widget (`statusText`) and a circular play/pause `InkWell` at its left.
 * - the composer bar at the bottom holds a microphone/send button that must NEVER be tapped!
 */
object FluffyChatUiTargets {
    private val DURATION_REGEX = Regex("^\\d{1,2}:\\d{2}$")

    private val COMPOSER_EXCLUDE_LABELS = listOf(
        "scrivi un messaggio",
        "write a message",
        "invia",
        "send",
        "registra",
        "record",
        "microfono",
        "microphone",
        "allega",
        "attach",
        "emoji",
    )

    private val PLAY_LABELS = listOf(
        "riproduci",
        "play",
        "ascolta",
        "listen",
        "messaggio vocale",
        "voice message",
        "audio",
    )

    fun isFluffyChatPackage(packageName: String?): Boolean =
        packageName?.lowercase()?.contains("fluffychat") == true

    private fun isComposerExcluded(node: UiNodeDescriptor): Boolean {
        if (node.isEditable) return true
        val lower = "${node.text} ${node.contentDescription}".lowercase()
        return COMPOSER_EXCLUDE_LABELS.any { lower.contains(it) }
    }

    /**
     * Selects the play button (or SeekBar fallback, since tapping `Slider` in `audio_player.dart`
     * invokes `_onButtonTap()`!) of the most recent (bottom-most) voice message currently on screen.
     */
    fun selectLatestVoicePlayCandidate(nodes: List<UiNodeDescriptor>): UiNodeDescriptor? {
        val visible = nodes.filter { !it.isPassword && it.width > 0 && it.height > 0 && !isComposerExcluded(it) }
        if (visible.isEmpty()) return null

        // Strategy 1: explicit audio/play semantic button labels (if future FluffyChat builds add them)
        val labeledPlay = visible
            .filter { node ->
                node.isClickable && PLAY_LABELS.any { l ->
                    node.label.contains(l, ignoreCase = true)
                }
            }
            .maxByOrNull { it.bottom }
        if (labeledPlay != null) return labeledPlay

        // Strategy 2: identify audio player rows via SeekBar or mm:ss duration label
        val audioAnchors = visible.filter { node ->
            val isSlider = node.className.contains("SeekBar", ignoreCase = true) ||
                node.className.contains("Slider", ignoreCase = true)
            val isDurationText = DURATION_REGEX.matches(node.text.trim()) ||
                DURATION_REGEX.matches(node.contentDescription.trim())
            isSlider || isDurationText
        }
        val bottomAnchor = audioAnchors.maxByOrNull { it.centerY } ?: return null

        // Find the clickable circular play button on the same row, to the left of the slider/duration
        val rowPlayButton = visible
            .filter { node ->
                node.isClickable &&
                    !node.className.contains("SeekBar", ignoreCase = true) &&
                    !node.className.contains("Slider", ignoreCase = true) &&
                    kotlin.math.abs(node.centerY - bottomAnchor.centerY) <= 120 &&
                    node.centerX < bottomAnchor.centerX &&
                    node.width <= 260 && node.height <= 260
            }
            .minByOrNull { it.left }

        if (rowPlayButton != null) return rowPlayButton

        // Strategy 3: fallback directly to the SeekBar of the bottom-most audio message
        val bottomSlider = audioAnchors
            .filter {
                it.className.contains("SeekBar", ignoreCase = true) ||
                    it.className.contains("Slider", ignoreCase = true)
            }
            .maxByOrNull { it.centerY }
        return bottomSlider ?: bottomAnchor
    }

    /** Matches a chat row in FluffyChat's conversation list by sender/room name using phonetic matching. */
    fun findChatRowCandidate(nodes: List<UiNodeDescriptor>, contactQuery: String): UiNodeDescriptor? {
        val query = ItalianPhoneticMatcher.clean(contactQuery)
        if (query.isEmpty()) return null
        return nodes
            .filter { !it.isPassword && !it.isEditable && it.label.isNotBlank() }
            .mapNotNull { node ->
                val score = matchTextScore(node.label, query)
                if (score >= 0.72) node to score else null
            }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun matchTextScore(label: String, query: String): Double {
        val cleaned = ItalianPhoneticMatcher.clean(label)
        if (cleaned == query) return 1.0
        if (cleaned.contains(query)) return 0.92
        val firstLine = label.lineSequence().firstOrNull()?.let { ItalianPhoneticMatcher.clean(it) }.orEmpty()
        return maxOf(
            ItalianPhoneticMatcher.similarityScore(firstLine, query),
            ItalianPhoneticMatcher.similarityScore(cleaned, query),
        )
    }
}

object ChatGptUiTargets {
    const val PACKAGE_NAME = "com.openai.chatgpt"

    val VOICE_BUTTON_LABELS = listOf(
        "avvia modalità vocale",
        "modalità vocale",
        "start voice mode",
        "voice mode",
        "usa la voce",
        "conversazione vocale",
        "use voice",
        "voice",
        "voce",
    )

    private val EXCLUDED_LABELS = listOf(
        "allega",
        "attach",
        "invia",
        "send",
        "detta",
        "dictate",
        "foto",
        "photo",
        "camera",
        "fotocamera",
        "file",
    )

    fun selectVoiceButtonCandidate(nodes: List<UiNodeDescriptor>): UiNodeDescriptor? {
        val clickable = nodes.filter { !it.isPassword && !it.isEditable && it.isClickable && it.width > 0 && it.height > 0 }
        if (clickable.isEmpty()) return null

        // Priority 1: exact / ordered semantic label matches
        for (candidateLabel in VOICE_BUTTON_LABELS) {
            val found = clickable.firstOrNull { node ->
                val lbl = node.label.lowercase()
                lbl == candidateLabel || (lbl.contains(candidateLabel) && EXCLUDED_LABELS.none { lbl.contains(it) })
            }
            if (found != null) return found
        }

        // Priority 2: bottom-right compact clickable button in the composer area
        val maxBottom = clickable.maxOfOrNull { it.bottom } ?: return null
        return clickable
            .filter { node ->
                val lbl = node.label.lowercase()
                node.bottom >= (maxBottom - 360) &&
                    node.width <= 260 &&
                    node.height <= 260 &&
                    EXCLUDED_LABELS.none { lbl.contains(it) }
            }
            .maxWithOrNull(compareBy<UiNodeDescriptor> { it.right }.thenBy { it.bottom })
    }
}

object GenericScreenTargets {
    /** Fuzzy + Italian-phonetic clickable element finder skipping blocked/sensitive nodes. */
    fun findBestClickableByLabel(
        nodes: List<UiNodeDescriptor>,
        spokenLabel: String,
        packageName: String?,
    ): UiNodeDescriptor? {
        val query = ItalianPhoneticMatcher.clean(spokenLabel)
        if (query.isEmpty() || AccessibilitySafetyPolicy.isPackageBlocked(packageName)) return null

        var bestNode: UiNodeDescriptor? = null
        var bestScore = 0.0

        for (node in nodes) {
            if (node.isPassword || node.width <= 0 || node.height <= 0) continue
            val candidateLabel = node.label
            if (candidateLabel.isBlank() || AccessibilitySafetyPolicy.isActionBlocked(candidateLabel)) continue

            val cleaned = ItalianPhoneticMatcher.clean(candidateLabel)
            val score = when {
                cleaned == query -> 1.0
                cleaned.contains(query) -> 0.90 + (if (node.isClickable) 0.05 else 0.0)
                else -> {
                    val sim = ItalianPhoneticMatcher.similarityScore(cleaned, query)
                    if (node.isClickable) sim + 0.03 else sim
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestNode = node
            }
        }
        return if (bestScore >= 0.68) bestNode else null
    }

    /** Produces a concise TTS-friendly summary of visible non-sensitive text on screen. */
    fun extractScreenSummary(
        nodes: List<UiNodeDescriptor>,
        packageName: String?,
        maxChars: Int = 320,
    ): String {
        if (AccessibilitySafetyPolicy.isPackageBlocked(packageName)) {
            return ""
        }
        val seen = LinkedHashSet<String>()
        for (node in nodes.sortedWith(compareBy<UiNodeDescriptor> { it.top }.thenBy { it.left })) {
            if (node.isPassword || node.isEditable) continue
            val txt = node.text.trim().ifBlank { node.contentDescription.trim() }
            if (txt.length < 2) continue
            seen.add(txt.replace(Regex("\\s+"), " "))
            if (seen.sumOf { it.length + 2 } >= maxChars) break
        }
        val joined = seen.joinToString(". ")
        return if (joined.length > maxChars) {
            joined.substring(0, maxChars).trimEnd() + "…"
        } else {
            joined
        }
    }

    /** Builds the Kev `/v1/systemone` compatible candidate action list + deterministic signature. */
    fun extractPilotCandidates(
        nodes: List<UiNodeDescriptor>,
        packageName: String?,
        maxClicks: Int = 12,
        maxScrolls: Int = 2,
    ): PilotSnapshot {
        if (AccessibilitySafetyPolicy.isPackageBlocked(packageName)) {
            return PilotSnapshot(packageName.orEmpty(), emptyList())
        }
        val candidates = ArrayList<PilotCandidate>()
        val dedupe = HashSet<String>()
        var clickCount = 0
        var scrollCount = 0

        for (node in nodes) {
            if (node.isPassword || node.isEditable || node.width <= 0 || node.height <= 0) continue
            val rawLabel = node.label.ifBlank { node.viewId?.substringAfter(":id/")?.replace('_', ' ').orEmpty() }
            val label = rawLabel.replace('\n', ' ').replace(Regex("\\s+"), " ").trim().take(88)
            if (label.isEmpty() || AccessibilitySafetyPolicy.isActionBlocked(label)) continue

            if (node.isClickable && clickCount < maxClicks) {
                val key = "click:$label:${node.boundsKey}"
                if (dedupe.add(key)) {
                    candidates.add(
                        PilotCandidate(
                            key = "tap_$clickCount",
                            title = "Tap '$label'",
                            type = "click",
                            nodeIndex = node.index,
                            boundsKey = node.boundsKey,
                        )
                    )
                    clickCount += 1
                }
            }
            if (node.isScrollable && scrollCount < maxScrolls) {
                val key = "scroll:$label:${node.boundsKey}"
                if (dedupe.add(key)) {
                    candidates.add(
                        PilotCandidate(
                            key = "scroll_$scrollCount",
                            title = "Scroll forward '$label'",
                            type = "scroll",
                            nodeIndex = node.index,
                            boundsKey = node.boundsKey,
                        )
                    )
                    scrollCount += 1
                }
            }
        }
        candidates.add(PilotCandidate("back", "Go back one screen", "back"))
        candidates.add(PilotCandidate("finish", "Stop: the goal is complete or no safe step", "finish"))
        return PilotSnapshot(packageName.orEmpty(), candidates)
    }
}
