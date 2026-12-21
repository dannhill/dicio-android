package org.stypox.dicio.skills.notify

/**
 * Cleans raw notification text before TTS readout while driving (inspired by `SpeakThat` and
 * `VoiceNotify`):
 * - replaces URLs with "un link" / "a link"
 * - strips markdown formatting (`**`, `__`, `~~`, `` ` ``)
 * - collapses excessive punctuation / emojis
 * - truncates very long messages cleanly at a word boundary
 * - detects voice/audio message notifications in Italian and English (e.g. FluffyChat Matrix events)
 */
object NotificationTextSanitizer {
    private val URL_REGEX = Regex("https?://\\S+|www\\.\\S+", RegexOption.IGNORE_CASE)
    private val MARKDOWN_REGEX = Regex("(\\*\\*|__|~~|```|`)")
    private val REPEATED_PUNCT_REGEX = Regex("([!?.]){2,}")
    private val EMOJI_RUN_REGEX = Regex("[\\p{So}\\p{Cn}\\uFE0F]{2,}")
    private val MULTISPACE_REGEX = Regex("\\s+")

    private val VOICE_MESSAGE_MARKERS = listOf(
        "ha inviato un file audio",
        "sent an audio file",
        "messaggio vocale",
        "voice message",
        "audio message",
        "nota vocale",
        "voice note",
        "🎤",
        "🎙",
    )

    fun isVoiceMessageText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        val lower = text.lowercase()
        return VOICE_MESSAGE_MARKERS.any { lower.contains(it) }
    }

    fun sanitizeForSpeech(
        raw: String,
        italian: Boolean = true,
        maxChars: Int = 220,
    ): String {
        if (raw.isBlank()) return ""
        val linkWord = if (italian) "un link" else "a link"
        var cleaned = raw
            .replace(URL_REGEX, linkWord)
            .replace(MARKDOWN_REGEX, "")
            .replace(EMOJI_RUN_REGEX, " ")
            .replace(REPEATED_PUNCT_REGEX, "$1")
            .replace(MULTISPACE_REGEX, " ")
            .trim()

        if (cleaned.length > maxChars) {
            val cut = cleaned.lastIndexOf(' ', startIndex = maxChars).takeIf { it > maxChars / 2 } ?: maxChars
            cleaned = cleaned.substring(0, cut).trimEnd(',', ';', ':') + "…"
        }
        return cleaned
    }
}
