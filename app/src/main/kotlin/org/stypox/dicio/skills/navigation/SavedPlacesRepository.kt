package org.stypox.dicio.skills.navigation

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.stypox.dicio.io.adaptive.ItalianPhoneticMatcher
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Pure-Kotlin storage for saved favorite navigation aliases (e.g. "casa" -> "Via Roma 10, Milano"). */
class SavedPlacesStore(private val storageFile: File?) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }
    private val lock = Any()
    private var places: MutableMap<String, String> = load()

    private fun load(): MutableMap<String, String> {
        val file = storageFile ?: return linkedMapOf()
        if (!file.exists()) return linkedMapOf()
        return try {
            json.decodeFromString<Map<String, String>>(file.readText()).toMutableMap()
        } catch (_: Throwable) {
            linkedMapOf()
        }
    }

    private fun saveLocked() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(places.toMap()))
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        } catch (_: Throwable) {
            // Keep running in memory
        }
    }

    fun savePlace(alias: String, address: String): Boolean {
        val key = normalizeAlias(alias)
        val value = address.trim()
        if (key.isEmpty() || value.isEmpty()) return false
        synchronized(lock) {
            places[key] = value
            saveLocked()
        }
        return true
    }

    fun removePlace(alias: String): Boolean {
        val key = normalizeAlias(alias)
        synchronized(lock) {
            val removed = places.remove(key) != null
            if (removed) saveLocked()
            return removed
        }
    }

    fun getAllPlaces(): Map<String, String> = synchronized(lock) {
        places.toSortedMap()
    }

    /**
     * Resolves a spoken destination (stripping leading Italian/English articles/prepositions)
     * against saved aliases with phonetic fallback. Returns `(alias, address)` or `null`.
     */
    fun resolve(spokenPlace: String): Pair<String, String>? {
        val cleaned = normalizeAlias(spokenPlace)
        if (cleaned.isEmpty()) return null
        val snapshot = synchronized(lock) { places.toMap() }
        snapshot[cleaned]?.let { return cleaned to it }

        var best: Pair<String, String>? = null
        var bestScore = 0.0
        for ((alias, address) in snapshot) {
            val score = ItalianPhoneticMatcher.similarityScore(cleaned, alias)
            if (score > bestScore) {
                bestScore = score
                best = alias to address
            }
        }
        return if (bestScore >= 0.86) best else null
    }

    companion object {
        private val LEADING_PREP_REGEX = Regex(
            "^(?:a\\s+la|alla|allo|all'|al|a|in|verso|il|lo|la|l'|my|the|to)\\s+"
        )

        fun normalizeAlias(raw: String): String {
            var s = raw.trim().lowercase().replace(Regex("[.,!?;:]+$"), "").trim()
            var prev: String
            do {
                prev = s
                s = s.replace(LEADING_PREP_REGEX, "").trim()
            } while (s != prev)
            return s
        }
    }
}

@Singleton
class SavedPlacesRepository @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val store = SavedPlacesStore(File(context.filesDir, "saved_places.json"))

    fun savePlace(alias: String, address: String): Boolean = store.savePlace(alias, address)
    fun removePlace(alias: String): Boolean = store.removePlace(alias)
    fun getAllPlaces(): Map<String, String> = store.getAllPlaces()
    fun resolve(spokenPlace: String): Pair<String, String>? = store.resolve(spokenPlace)
}
