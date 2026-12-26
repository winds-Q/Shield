package org.windsandroidapp.project.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.windsandroidapp.project.data.db.NoteEntity
import org.windsandroidapp.project.data.db.ShieldDatabase
import org.windsandroidapp.project.data.encryption.CryptoManager

class NoteRepository(
    private val db: ShieldDatabase,
    private val cryptoManager: CryptoManager
) {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1
    }

    fun getAllNotes(): List<NoteEntity> = db.getAllNotes()

    /**
     * Searches both title and decrypted note content (F-04 requirement).
     */
    fun searchNotes(query: String): List<NoteEntity> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return db.getAllNotes()
        return db.getAllNotes().filter { note ->
            if (note.title.contains(trimmed, ignoreCase = true)) {
                true
            } else {
                runCatching { decryptContent(note).contains(trimmed, ignoreCase = true) }
                    .getOrDefault(false)
            }
        }
    }

    fun getNoteById(id: Long): NoteEntity? = db.getNoteById(id)

    fun decryptContent(entity: NoteEntity): String =
        cryptoManager.decrypt(entity.contentEncrypted, entity.contentIv)

    fun createNote(title: String, plaintextContent: String, folderId: Long? = null): Long {
        val (iv, encrypted) = cryptoManager.encrypt(plaintextContent)
        val now = System.currentTimeMillis()
        val id = db.insertNote(
            NoteEntity(
                title = title,
                contentEncrypted = encrypted,
                contentIv = iv,
                folderId = folderId,
                createdAt = now,
                updatedAt = now
            )
        )
        notifyChanged()
        return id
    }

    fun updateNote(id: Long, title: String, plaintextContent: String) {
        val existing = db.getNoteById(id) ?: return
        val (iv, encrypted) = cryptoManager.encrypt(plaintextContent)
        db.updateNote(
            existing.copy(
                title = title,
                contentEncrypted = encrypted,
                contentIv = iv,
                updatedAt = System.currentTimeMillis()
            )
        )
        notifyChanged()
    }

    fun moveToFolder(id: Long, folderId: Long?) {
        db.updateNoteFolder(id, folderId)
        notifyChanged()
    }

    fun deleteNote(id: Long) {
        db.deleteNote(id)
        notifyChanged()
    }

    fun deleteNote(entity: NoteEntity) {
        db.deleteNote(entity.id)
        notifyChanged()
    }
}
