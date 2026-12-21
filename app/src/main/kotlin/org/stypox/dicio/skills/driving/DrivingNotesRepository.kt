package org.stypox.dicio.skills.driving

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class DrivingNote(
    val id: String,
    val text: String,
    val createdAtMs: Long,
)

class DrivingNotesStore(
    private val storageFile: File?,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }
    private val lock = Any()
    private var notes: MutableList<DrivingNote> = load()

    private fun load(): MutableList<DrivingNote> {
        val file = storageFile ?: return mutableListOf()
        if (!file.exists()) return mutableListOf()
        return try {
            json.decodeFromString<List<DrivingNote>>(file.readText()).toMutableList()
        } catch (_: Throwable) {
            mutableListOf()
        }
    }

    private fun saveLocked() {
        val file = storageFile ?: return
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json.encodeToString(notes.toList()))
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        } catch (_: Throwable) {
            // Keep in-memory notes usable
        }
    }

    fun addNote(text: String): DrivingNote? {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return null
        val note = DrivingNote(
            id = UUID.randomUUID().toString(),
            text = cleaned,
            createdAtMs = clockMs(),
        )
        synchronized(lock) {
            notes.add(0, note)
            while (notes.size > MAX_NOTES) {
                notes.removeAt(notes.lastIndex)
            }
            saveLocked()
        }
        return note
    }

    fun getNotes(): List<DrivingNote> = synchronized(lock) { notes.toList() }

    fun deleteNote(id: String): Boolean {
        synchronized(lock) {
            val removed = notes.removeAll { it.id == id }
            if (removed) saveLocked()
            return removed
        }
    }

    fun clearNotes() {
        synchronized(lock) {
            notes.clear()
            saveLocked()
        }
    }

    companion object {
        private const val MAX_NOTES = 100
    }
}

@Singleton
class DrivingNotesRepository @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val store = DrivingNotesStore(File(context.filesDir, "driving_notes.json"))

    fun addNote(text: String): DrivingNote? = store.addNote(text)
    fun getNotes(): List<DrivingNote> = store.getNotes()
    fun deleteNote(id: String): Boolean = store.deleteNote(id)
    fun clearNotes() = store.clearNotes()
}
