package org.stypox.dicio.io.adaptive

import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class AdaptiveVoiceState(
    val aliases: Map<String, String> = emptyMap(),
    val candidateCounts: Map<String, Int> = emptyMap(),
    val termFrequencies: Map<String, Int> = emptyMap(),
)

/**
 * Pure-Kotlin adaptive voice personalization engine (unit-testable without Android).
 *
 * Implements:
 * 1. Default Italian phonetic/brand corrections (`pai pai` -> `pipepipe`, `flafi chat` -> `fluffychat`, ...).
 * 2. User-taught persistent alias rules (`"quando dico X intendi Y"`).
 * 3. Implicit self-correction learning: remembers a recent failed utterance; if a successful command
 *    follows within [SELF_CORRECTION_WINDOW_MS] with strong phonetic similarity, counts the pair and
 *    auto-promotes it to an active alias after [PROMOTION_THRESHOLD] occurrences.
 * 4. Dynamic hotword generation (`/`-separated) for Sherpa-ONNX `OfflineRecognizer.createStream(hotwords)`.
 */
class AdaptiveVoiceEngine(
    private val storageFile: File?,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    private val lock = Any()
    private var state: AdaptiveVoiceState = loadState()
    private var lastFailedUtterance: String? = null
    private var lastFailedAtMs: Long = 0L

    private fun loadState(): AdaptiveVoiceState {
        val file = storageFile ?: return AdaptiveVoiceState()
        if (!file.exists()) return AdaptiveVoiceState()
        return try {
            json.decodeFromString(AdaptiveVoiceState.serializer(), file.readText())
        } catch (_: Throwable) {
            AdaptiveVoiceState()
        }
    }

    private fun saveStateLocked() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(AdaptiveVoiceState.serializer(), state))
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        } catch (_: Throwable) {
            // Keep in-memory state working even if persistence fails
        }
    }

    fun normalizeUtterance(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return trimmed

        val activeAliases = synchronized(lock) { state.aliases }
        // User aliases override defaults; longer phrases are applied first to avoid partial clobbering
        val allRules = (DEFAULT_CORRECTIONS + activeAliases)
            .entries
            .sortedByDescending { it.key.length }

        var result = trimmed.lowercase()
            .replace(TRAILING_PUNCT_REGEX, "")
            .replace(MULTISPACE_REGEX, " ")
            .trim()

        for ((from, to) in allRules) {
            val cleanFrom = from.trim().lowercase()
            if (cleanFrom.isEmpty() || cleanFrom == to.trim().lowercase()) continue
            val pattern = Regex("(?<!\\p{L})${Regex.escape(cleanFrom)}(?!\\p{L})")
            result = result.replace(pattern, to.trim().lowercase())
        }
        return result.replace(MULTISPACE_REGEX, " ").trim()
    }

    /**
     * Expands ASR alternatives with their normalized counterparts, keeping both so deterministic
     * matchers gain phonetic resilience without losing exact original phrasing.
     */
    fun expandCandidates(utterances: List<String>, enabled: Boolean = true): List<String> {
        if (!enabled) return utterances
        val expanded = LinkedHashSet<String>()
        for (raw in utterances) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val normalized = normalizeUtterance(trimmed)
            if (normalized.isNotEmpty()) expanded.add(normalized)
            expanded.add(trimmed)
        }
        return expanded.toList()
    }

    fun addAlias(spokenFrom: String, targetTo: String): Boolean {
        val key = cleanAliasKey(spokenFrom)
        val value = targetTo.trim().lowercase()
        if (key.isEmpty() || value.isEmpty() || key == value) return false
        synchronized(lock) {
            state = state.copy(
                aliases = state.aliases + (key to value),
                termFrequencies = state.termFrequencies + (value to ((state.termFrequencies[value] ?: 0) + 1)),
            )
            saveStateLocked()
        }
        return true
    }

    fun removeAlias(spokenFrom: String): Boolean {
        val key = cleanAliasKey(spokenFrom)
        synchronized(lock) {
            if (!state.aliases.containsKey(key)) return false
            state = state.copy(aliases = state.aliases - key)
            saveStateLocked()
        }
        return true
    }

    fun listAliases(): Map<String, String> = synchronized(lock) {
        state.aliases.toSortedMap()
    }

    fun recordTermUsage(term: String, weight: Int = 1) {
        val cleaned = cleanAliasKey(term)
        if (cleaned.length < 2 || cleaned.length > 40) return
        synchronized(lock) {
            val next = (state.termFrequencies[cleaned] ?: 0) + weight.coerceAtLeast(1)
            val trimmed = (state.termFrequencies + (cleaned to next))
                .entries
                .sortedByDescending { it.value }
                .take(MAX_TRACKED_TERMS)
                .associate { it.key to it.value }
            state = state.copy(termFrequencies = trimmed)
            saveStateLocked()
        }
    }

    fun recordUnmatchedUtterance(utterance: String) {
        val cleaned = cleanAliasKey(utterance)
        if (cleaned.length < 3) return
        synchronized(lock) {
            lastFailedUtterance = cleaned
            lastFailedAtMs = clockMs()
        }
    }

    /**
     * Records a successfully matched utterance; if a similar failed utterance arrived within
     * [SELF_CORRECTION_WINDOW_MS], counts the correction candidate and auto-promotes it once it
     * reaches [PROMOTION_THRESHOLD].
     *
     * @return the newly promoted `from to` pair if promotion occurred, or `null`.
     */
    fun recordSuccessfulUtterance(utterance: String): Pair<String, String>? {
        val cleanedSuccess = cleanAliasKey(utterance)
        if (cleanedSuccess.length < 3) return null
        val now = clockMs()
        synchronized(lock) {
            val failed = lastFailedUtterance
            val elapsed = now - lastFailedAtMs
            lastFailedUtterance = null
            lastFailedAtMs = 0L

            // Track key entity tokens from successful commands
            if (cleanedSuccess.length <= 32) {
                val freq = (state.termFrequencies[cleanedSuccess] ?: 0) + 1
                val updatedFreq = (state.termFrequencies + (cleanedSuccess to freq))
                    .entries
                    .sortedByDescending { it.value }
                    .take(MAX_TRACKED_TERMS)
                    .associate { it.key to it.value }
                state = state.copy(termFrequencies = updatedFreq)
            }

            if (failed != null && elapsed in 0..SELF_CORRECTION_WINDOW_MS && failed != cleanedSuccess) {
                val sim = ItalianPhoneticMatcher.similarityScore(failed, cleanedSuccess)
                if (sim in MIN_CORRECTION_SIMILARITY..0.99) {
                    val pairKey = "$failed=>$cleanedSuccess"
                    val newCount = (state.candidateCounts[pairKey] ?: 0) + 1
                    if (newCount >= PROMOTION_THRESHOLD && !state.aliases.containsKey(failed)) {
                        state = state.copy(
                            aliases = state.aliases + (failed to cleanedSuccess),
                            candidateCounts = state.candidateCounts - pairKey,
                        )
                        saveStateLocked()
                        return failed to cleanedSuccess
                    } else {
                        state = state.copy(
                            candidateCounts = state.candidateCounts + (pairKey to newCount),
                        )
                        saveStateLocked()
                        return null
                    }
                }
            }
            saveStateLocked()
            return null
        }
    }

    /**
     * Generates a `/`-separated hotwords string ready for `OfflineRecognizer.createStream(hotwords)`.
     * Prioritizes core driving commands, user-defined alias targets, extra contextual terms (saved
     * places, recent FluffyChat senders, installed apps), and high-frequency learned phrases.
     */
    fun buildDynamicHotwords(
        extraTerms: Collection<String> = emptyList(),
        maxHotwords: Int = DEFAULT_MAX_HOTWORDS,
    ): String {
        val snapshot = synchronized(lock) { state }
        val ranked = LinkedHashSet<String>()

        fun addTerm(raw: String) {
            val cleaned = raw.trim().lowercase()
                .replace("/", " ")
                .replace(NON_HOTWORD_CHAR_REGEX, " ")
                .replace(MULTISPACE_REGEX, " ")
                .trim()
            if (cleaned.length >= 2 && cleaned.length <= 36) {
                ranked.add(cleaned)
            }
        }

        CORE_DRIVING_HOTWORDS.forEach(::addTerm)
        snapshot.aliases.values.forEach(::addTerm)
        extraTerms.forEach(::addTerm)
        snapshot.termFrequencies.entries
            .sortedByDescending { it.value }
            .forEach { addTerm(it.key) }

        return ranked.take(maxHotwords.coerceAtLeast(1)).joinToString("/")
    }

    private fun cleanAliasKey(text: String): String =
        text.trim().lowercase()
            .replace(TRAILING_PUNCT_REGEX, "")
            .replace(MULTISPACE_REGEX, " ")
            .trim()

    companion object {
        const val SELF_CORRECTION_WINDOW_MS = 20_000L
        const val PROMOTION_THRESHOLD = 2
        const val MIN_CORRECTION_SIMILARITY = 0.58
        const val DEFAULT_MAX_HOTWORDS = 80
        private const val MAX_TRACKED_TERMS = 120

        private val TRAILING_PUNCT_REGEX = Regex("[.,!?;:]+$")
        private val MULTISPACE_REGEX = Regex("\\s+")
        private val NON_HOTWORD_CHAR_REGEX = Regex("[^\\p{L}\\d\\s]")

        val DEFAULT_CORRECTIONS: Map<String, String> = mapOf(
            "pai pai" to "pipepipe",
            "pipe pipe" to "pipepipe",
            "paipe paipe" to "pipepipe",
            "paip paip" to "pipepipe",
            "flafi chat" to "fluffychat",
            "flaffi chat" to "fluffychat",
            "fluffy chat" to "fluffychat",
            "flaffy chat" to "fluffychat",
            "flaficiat" to "fluffychat",
            "ciat gipiti" to "chatgpt",
            "ciat gpt" to "chatgpt",
            "chat g p t" to "chatgpt",
            "chat gpt" to "chatgpt",
            "gugol maps" to "google maps",
            "google map" to "google maps",
            "skipa" to "skippa",
            "schippa" to "skippa",
            "scippa" to "skippa",
            "refrescia" to "refresha",
        )

        val CORE_DRIVING_HOTWORDS: List<String> = listOf(
            "pipepipe",
            "fluffychat",
            "chatgpt",
            "google maps",
            "iscrizioni",
            "sottofondo",
            "skippa",
            "riproduci",
            "riavvolgi",
            "messaggio vocale",
            "modalità vocale",
            "senza pedaggi",
            "velocità",
            "sponsor",
            "segnami",
            "batteria",
            "schermo",
        )
    }
}

@Singleton
class AdaptiveVoiceMemory @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val engine = AdaptiveVoiceEngine(
        File(context.filesDir, "adaptive_voice_memory.json")
    )

    private val dynamicContacts = LinkedHashSet<String>()
    private val dynamicPlaces = LinkedHashSet<String>()
    @Volatile
    private var cachedAppLabels: List<String>? = null

    fun normalizeUtterance(raw: String): String = engine.normalizeUtterance(raw)

    fun expandCandidates(utterances: List<String>, enabled: Boolean = true): List<String> =
        engine.expandCandidates(utterances, enabled)

    fun addAlias(spokenFrom: String, targetTo: String): Boolean =
        engine.addAlias(spokenFrom, targetTo)

    fun removeAlias(spokenFrom: String): Boolean =
        engine.removeAlias(spokenFrom)

    fun listAliases(): Map<String, String> = engine.listAliases()

    fun recordUnmatchedUtterance(utterance: String) =
        engine.recordUnmatchedUtterance(utterance)

    fun recordSuccessfulUtterance(utterance: String): Pair<String, String>? =
        engine.recordSuccessfulUtterance(utterance)

    fun recordContactOrSender(name: String) {
        val clean = name.trim()
        if (clean.length in 2..32) {
            synchronized(dynamicContacts) {
                dynamicContacts.remove(clean)
                dynamicContacts.add(clean)
                while (dynamicContacts.size > 25) {
                    dynamicContacts.iterator().let { it.next(); it.remove() }
                }
            }
            engine.recordTermUsage(clean, weight = 1)
        }
    }

    fun recordPlaceAlias(alias: String) {
        val clean = alias.trim()
        if (clean.length in 2..32) {
            synchronized(dynamicPlaces) {
                dynamicPlaces.add(clean)
            }
            engine.recordTermUsage(clean, weight = 2)
        }
    }

    fun buildDynamicHotwords(maxHotwords: Int = AdaptiveVoiceEngine.DEFAULT_MAX_HOTWORDS): String {
        val contacts = synchronized(dynamicContacts) { dynamicContacts.toList().reversed() }
        val places = synchronized(dynamicPlaces) { dynamicPlaces.toList() }
        val apps = loadAppLabels().take(20)
        return engine.buildDynamicHotwords(
            extraTerms = places + contacts + apps,
            maxHotwords = maxHotwords,
        )
    }

    private fun loadAppLabels(): List<String> {
        cachedAppLabels?.let { return it }
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val pm = context.packageManager
            val labels = pm.queryIntentActivities(intent, 0)
                .mapNotNull { it.loadLabel(pm)?.toString()?.trim() }
                .filter { it.length in 2..24 }
                .distinct()
                .sorted()
            cachedAppLabels = labels
            labels
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to list launcher app labels for hotwords", t)
            emptyList()
        }
    }

    companion object {
        private const val TAG = "AdaptiveVoiceMemory"
    }
}
