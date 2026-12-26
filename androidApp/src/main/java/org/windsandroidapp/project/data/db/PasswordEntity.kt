package org.windsandroidapp.project.data.db

data class PasswordEntity(
    val id: Long = 0,
    val title: String,
    val username: String = "",
    val passwordEncrypted: ByteArray,
    val passwordIv: ByteArray,
    val website: String = "",
    val notesEncrypted: ByteArray? = null,
    val notesIv: ByteArray? = null,
    val folderId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PasswordEntity) return false
        return id == other.id &&
            title == other.title &&
            username == other.username &&
            passwordEncrypted.contentEquals(other.passwordEncrypted) &&
            passwordIv.contentEquals(other.passwordIv) &&
            website == other.website &&
            notesEncrypted.contentEquals(other.notesEncrypted) &&
            notesIv.contentEquals(other.notesIv) &&
            folderId == other.folderId &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + title.hashCode()
        result = 31 * result + username.hashCode()
        result = 31 * result + passwordEncrypted.contentHashCode()
        result = 31 * result + passwordIv.contentHashCode()
        result = 31 * result + website.hashCode()
        result = 31 * result + (notesEncrypted?.contentHashCode() ?: 0)
        result = 31 * result + (notesIv?.contentHashCode() ?: 0)
        result = 31 * result + (folderId?.hashCode() ?: 0)
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
