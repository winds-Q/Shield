package org.windsandroidapp.project.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.windsandroidapp.project.data.db.PasswordEntity
import org.windsandroidapp.project.data.db.ShieldDatabase
import org.windsandroidapp.project.data.encryption.CryptoManager

class PasswordRepository(
    private val db: ShieldDatabase,
    private val cryptoManager: CryptoManager
) {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1
    }

    fun getAllPasswords(): List<PasswordEntity> = db.getAllPasswords()
    fun searchPasswords(query: String): List<PasswordEntity> = db.searchPasswords(query)
    fun getPasswordById(id: Long): PasswordEntity? = db.getPasswordById(id)

    fun decryptPassword(entity: PasswordEntity): String =
        cryptoManager.decrypt(entity.passwordEncrypted, entity.passwordIv)

    fun decryptNotes(entity: PasswordEntity): String? {
        val encrypted = entity.notesEncrypted ?: return null
        val iv = entity.notesIv ?: return null
        return cryptoManager.decrypt(encrypted, iv)
    }

    fun createPassword(
        title: String,
        username: String,
        plaintextPassword: String,
        website: String,
        plaintextNotes: String?,
        folderId: Long? = null
    ): Long {
        val now = System.currentTimeMillis()
        val (pwIv, pwEncrypted) = cryptoManager.encrypt(plaintextPassword)
        var notesIv: ByteArray? = null
        var notesEncrypted: ByteArray? = null
        if (!plaintextNotes.isNullOrEmpty()) {
            val (nIv, nEnc) = cryptoManager.encrypt(plaintextNotes)
            notesIv = nIv
            notesEncrypted = nEnc
        }
        val id = db.insertPassword(
            PasswordEntity(
                title = title,
                username = username,
                passwordEncrypted = pwEncrypted,
                passwordIv = pwIv,
                website = website,
                notesEncrypted = notesEncrypted,
                notesIv = notesIv,
                folderId = folderId,
                createdAt = now,
                updatedAt = now
            )
        )
        notifyChanged()
        return id
    }

    fun updatePassword(
        id: Long,
        title: String,
        username: String,
        plaintextPassword: String,
        website: String,
        plaintextNotes: String?
    ) {
        val existing = db.getPasswordById(id) ?: return
        val (pwIv, pwEncrypted) = cryptoManager.encrypt(plaintextPassword)
        val notePair = plaintextNotes?.takeIf { it.isNotEmpty() }?.let { cryptoManager.encrypt(it) }
        db.updatePassword(
            existing.copy(
                title = title,
                username = username,
                passwordEncrypted = pwEncrypted,
                passwordIv = pwIv,
                website = website,
                notesEncrypted = notePair?.second,
                notesIv = notePair?.first,
                updatedAt = System.currentTimeMillis()
            )
        )
        notifyChanged()
    }

    fun moveToFolder(id: Long, folderId: Long?) {
        db.updatePasswordFolder(id, folderId)
        notifyChanged()
    }

    fun deletePassword(id: Long) {
        db.deletePassword(id)
        notifyChanged()
    }

    fun deletePassword(entity: PasswordEntity) {
        db.deletePassword(entity.id)
        notifyChanged()
    }
}
