package org.windsandroidapp.project.data.db

data class VaultFileEntity(
    val id: Long = 0,
    val storageName: String,
    val nameEncrypted: ByteArray,
    val nameIv: ByteArray,
    val mimeType: String = "application/octet-stream",
    val category: String = "OTHER",
    val sizeBytes: Long = 0L,
    val notesEncrypted: ByteArray? = null,
    val notesIv: ByteArray? = null,
    val folderId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VaultFileEntity) return false
        return id == other.id &&
            storageName == other.storageName &&
            nameEncrypted.contentEquals(other.nameEncrypted) &&
            nameIv.contentEquals(other.nameIv) &&
            mimeType == other.mimeType &&
            category == other.category &&
            sizeBytes == other.sizeBytes &&
            notesEncrypted.contentEquals(other.notesEncrypted) &&
            notesIv.contentEquals(other.notesIv) &&
            folderId == other.folderId &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + storageName.hashCode()
        result = 31 * result + nameEncrypted.contentHashCode()
        result = 31 * result + nameIv.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + category.hashCode()
        result = 31 * result + sizeBytes.hashCode()
        result = 31 * result + (notesEncrypted?.contentHashCode() ?: 0)
        result = 31 * result + (notesIv?.contentHashCode() ?: 0)
        result = 31 * result + (folderId?.hashCode() ?: 0)
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
