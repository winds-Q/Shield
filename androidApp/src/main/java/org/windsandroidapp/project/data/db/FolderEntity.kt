package org.windsandroidapp.project.data.db

data class FolderEntity(
    val id: Long = 0,
    val scope: String,
    val parentId: Long? = null,
    val nameEncrypted: ByteArray,
    val nameIv: ByteArray,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FolderEntity) return false
        return id == other.id &&
            scope == other.scope &&
            parentId == other.parentId &&
            nameEncrypted.contentEquals(other.nameEncrypted) &&
            nameIv.contentEquals(other.nameIv) &&
            createdAt == other.createdAt &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + scope.hashCode()
        result = 31 * result + (parentId?.hashCode() ?: 0)
        result = 31 * result + nameEncrypted.contentHashCode()
        result = 31 * result + nameIv.contentHashCode()
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
