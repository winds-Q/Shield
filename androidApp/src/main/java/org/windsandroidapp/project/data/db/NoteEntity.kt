package org.windsandroidapp.project.data.db

data class NoteEntity(
    val id: Long = 0,
    val title: String,
    val contentEncrypted: ByteArray,
    val contentIv: ByteArray,
    val folderId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NoteEntity) return false
        return id == other.id &&
            title == other.title &&
            contentEncrypted.contentEquals(other.contentEncrypted) &&
            contentIv.contentEquals(other.contentIv) &&
            folderId == other.folderId &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + title.hashCode()
        result = 31 * result + contentEncrypted.contentHashCode()
        result = 31 * result + contentIv.contentHashCode()
        result = 31 * result + (folderId?.hashCode() ?: 0)
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
