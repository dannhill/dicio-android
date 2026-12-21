package org.stypox.dicio.io.speech

/**
 * Rewrites English app/tech brand names into Italian-phonetic equivalents right before neural
 * Piper synthesis (inspired by `HayaiTTS`'s pronunciation table), keeping displayed UI text untouched.
 */
object ItalianTtsPronunciationFixer {
    private val RULES: List<Pair<Regex, String>> = listOf(
        Regex("(?i)\\bpipepipe\\b") to "Paip Paip",
        Regex("(?i)\\bpipe\\s+pipe\\b") to "Paip Paip",
        Regex("(?i)\\bfluffychat\\b") to "Flaffi Ciat",
        Regex("(?i)\\bfluffy\\s+chat\\b") to "Flaffi Ciat",
        Regex("(?i)\\bchatgpt\\b") to "Ciat Gi Pi Ti",
        Regex("(?i)\\bchat\\s+gpt\\b") to "Ciat Gi Pi Ti",
        Regex("(?i)\\bgoogle\\s+maps\\b") to "Gugol Meps",
        Regex("(?i)\\bbluetooth\\b") to "Blutut",
        Regex("(?i)\\bwhatsapp\\b") to "Uozapp",
        Regex("(?i)\\byoutube\\b") to "Iutiub",
        Regex("(?i)\\bspotify\\b") to "Spotifai",
        Regex("(?i)\\bplaylist\\b") to "Pleilist",
        Regex("(?i)\\bpodcast\\b") to "Podcàst",
        Regex("(?i)\\bgrapheneos\\b") to "Grafin O Esse",
    )

    fun fix(text: String): String {
        var result = text
        for ((pattern, replacement) in RULES) {
            result = result.replace(pattern, replacement)
        }
        return result
    }
}
