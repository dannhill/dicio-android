package org.stypox.dicio.io.adaptive

import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

/**
 * Lightweight Italian-oriented phonetic normalizer inspired by `outspoke`'s phonetic matching
 * and Dicio issue #463 (`phonomatic`), used to tolerate minor ASR spelling/pronunciation drift
 * when matching app names, FluffyChat rooms, saved places, UI buttons, and implicit corrections.
 */
object ItalianPhoneticMatcher {
    private val DIACRITICS = Regex("\\p{InCombiningDiacriticalMarks}+")
    private val NON_ALNUM = Regex("[^a-z0-9\\s]")
    private val MULTISPACE = Regex("\\s+")

    /** Strips accents, punctuation, and extra whitespace; lowercases cleanly. */
    fun clean(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        return decomposed
            .replace(DIACRITICS, "")
            .replace(NON_ALNUM, " ")
            .replace(MULTISPACE, " ")
            .trim()
    }

    /**
     * Generates a coarse Italian phonetic key collapsing frequent ASR homophones:
     * - silent `h`
     * - `ph -> f`, `ck -> k`, `qu -> k`, `y -> i`, `w -> u`
     * - foreign `ch(a|o|u) -> ti(a|o|u)` (Italian never uses `ch` before `a/o/u`), native `ch -> k`
     * - `ci/ce -> ti/te`, `j -> g`, `gh -> g`, `gn -> n`, `gl -> l`, `sc(e|i) -> s`
     * - `c(a|o|u)` -> `k`, double consonants collapsed (`ll -> l`, `ff -> f`, etc.)
     */
    fun phoneticKey(text: String): String {
        val cleaned = clean(text)
        if (cleaned.isEmpty()) return ""

        val sb = StringBuilder(cleaned.length)
        var s = cleaned
            .replace("ph", "f")
            .replace("ck", "k")
            .replace("qu", "k")
            .replace("sch", "sk")
            .replace("sci", "si")
            .replace("sce", "se")
            .replace("cha", "tia")
            .replace("cho", "tio")
            .replace("chu", "tiu")
            .replace("ch", "k")
            .replace("gh", "g")
            .replace("gn", "n")
            .replace("gli", "li")
            .replace("gl", "l")
            .replace("ci", "ti")
            .replace("ce", "te")
            .replace("j", "g")
            .replace("z", "s")
            .replace("y", "i")
            .replace("w", "u")
            .replace("x", "ks")
            .replace("h", "")
            .replace("c", "k")
            .replace("q", "k")
            .replace("v", "b")

        // Collapse duplicate consecutive letters (keep spaces intact)
        var prev = '\u0000'
        for (ch in s) {
            if (ch == ' ' || ch != prev) {
                sb.append(ch)
                prev = ch
            }
        }
        return sb.toString().replace(MULTISPACE, " ").trim()
    }

    /** Normalized Levenshtein similarity in [0.0, 1.0]. */
    fun editSimilarity(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val dist = levenshtein(a, b)
        return 1.0 - dist.toDouble() / max(a.length, b.length).toDouble()
    }

    /** Combined textual + Italian phonetic similarity score in [0.0, 1.0]. */
    fun similarityScore(a: String, b: String): Double {
        val ca = clean(a)
        val cb = clean(b)
        if (ca.isEmpty() || cb.isEmpty()) return 0.0
        if (ca == cb) return 1.0
        val textSim = editSimilarity(ca, cb)
        val phonSim = editSimilarity(phoneticKey(ca), phoneticKey(cb))
        // Also compare with spaces removed for merged words ("fluffy chat" vs "fluffychat")
        val compactSim = editSimilarity(
            phoneticKey(ca).replace(" ", ""),
            phoneticKey(cb).replace(" ", ""),
        )
        return max(textSim, max(phonSim, compactSim))
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in a.indices) {
            curr[0] = i + 1
            val ca = a[i]
            for (j in b.indices) {
                val cost = if (ca == b[j]) 0 else 1
                curr[j + 1] = min(min(curr[j] + 1, prev[j + 1] + 1), prev[j] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }
}
