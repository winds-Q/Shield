package org.windsandroidapp.project.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.windsandroidapp.project.data.db.FolderEntity
import org.windsandroidapp.project.data.db.ShieldDatabase
import org.windsandroidapp.project.data.encryption.CryptoManager

enum class FolderScope(val code: String) {
    PASSWORD("PASSWORD"),
    NOTE("NOTE"),
    VAULT("VAULT");

    companion object {
        fun fromCode(code: String): FolderScope = entries.firstOrNull { it.code == code } ?: VAULT
    }
}

data class FolderItem(
    val id: Long,
    val scope: FolderScope,
    val parentId: Long?,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long
)

data class FolderPathOption(
    val folderId: Long?,
    val displayPath: String,
    val depth: Int
)

/**
 * Pure helper functions for folder tree navigation and path formatting (unit-testable on JVM).
 */
object FolderTreeHelper {

    /**
     * Returns breadcrumb chain from top-most ancestor down to [currentFolderId] (inclusive).
     * Empty list means root directory. Guards against malformed cycles.
     */
    fun buildBreadcrumbs(allFolders: List<FolderItem>, currentFolderId: Long?): List<FolderItem> {
        if (currentFolderId == null) return emptyList()
        val byId = allFolders.associateBy { it.id }
        val chain = mutableListOf<FolderItem>()
        val visited = HashSet<Long>()
        var cursor: Long? = currentFolderId
        while (cursor != null && visited.add(cursor)) {
            val folder = byId[cursor] ?: break
            chain.add(folder)
            cursor = folder.parentId
        }
        return chain.reversed()
    }

    /**
     * Returns a flat list of move-destination options starting with Root, followed by folders
     * in hierarchical DFS order with readable path strings.
     */
    fun buildMoveOptions(
        allFolders: List<FolderItem>,
        rootLabel: String = "根目录（未分组）",
        excludeSubtreeOf: Long? = null
    ): List<FolderPathOption> {
        val result = mutableListOf(FolderPathOption(null, rootLabel, 0))
        val childrenByParent = allFolders.groupBy { it.parentId }

        fun dfs(parentId: Long?, prefix: String, depth: Int, visited: MutableSet<Long>) {
            val children = childrenByParent[parentId].orEmpty().sortedBy { it.name.lowercase() }
            for (child in children) {
                if (child.id == excludeSubtreeOf || !visited.add(child.id)) continue
                val path = if (prefix.isEmpty()) child.name else "$prefix / ${child.name}"
                result.add(FolderPathOption(child.id, path, depth))
                dfs(child.id, path, depth + 1, visited)
            }
        }

        dfs(null, "", 1, HashSet())
        return result
    }

    /**
     * Collects [rootFolderId] and all of its descendant folder IDs (cycle-safe).
     */
    fun collectSubtreeIds(allFolders: List<FolderItem>, rootFolderId: Long): Set<Long> {
        val childrenByParent = allFolders.groupBy { it.parentId }
        val result = HashSet<Long>()
        val queue = ArrayDeque<Long>()
        queue.add(rootFolderId)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!result.add(id)) continue
            childrenByParent[id].orEmpty().forEach { child ->
                if (child.id !in result) queue.add(child.id)
            }
        }
        return result
    }

    /**
     * Builds a map of folderId -> readable path string (e.g. "工作 / 合同").
     */
    fun buildPathMap(allFolders: List<FolderItem>): Map<Long, String> {
        val map = HashMap<Long, String>(allFolders.size)
        for (folder in allFolders) {
            val chain = buildBreadcrumbs(allFolders, folder.id)
            if (chain.isNotEmpty()) {
                map[folder.id] = chain.joinToString(" / ") { it.name }
            }
        }
        return map
    }
}

class FolderRepository(
    private val db: ShieldDatabase,
    private val cryptoManager: CryptoManager
) {
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun notifyChanged() {
        _version.value = _version.value + 1
    }

    fun getFolders(scope: FolderScope): List<FolderItem> =
        db.getFoldersByScope(scope.code).map { toItem(it) }

    fun createFolder(scope: FolderScope, name: String, parentId: Long? = null): FolderItem {
        val clean = name.trim()
        require(clean.isNotEmpty()) { "文件夹名称不能为空" }
        val (iv, enc) = cryptoManager.encrypt(clean)
        val now = System.currentTimeMillis()
        val entity = FolderEntity(
            scope = scope.code,
            parentId = parentId,
            nameEncrypted = enc,
            nameIv = iv,
            createdAt = now,
            updatedAt = now
        )
        val id = db.insertFolder(entity)
        notifyChanged()
        return FolderItem(id, scope, parentId, clean, now, now)
    }

    fun renameFolder(id: Long, newName: String) {
        val existing = db.getFolderById(id) ?: return
        val clean = newName.trim()
        require(clean.isNotEmpty()) { "文件夹名称不能为空" }
        val (iv, enc) = cryptoManager.encrypt(clean)
        db.updateFolder(
            existing.copy(
                nameEncrypted = enc,
                nameIv = iv,
                updatedAt = System.currentTimeMillis()
            )
        )
        notifyChanged()
    }

    /**
     * Deletes the folder and safely moves its child folders and items up to its parent directory.
     */
    fun deleteFolder(id: Long) {
        db.deleteFolderAndReparentChildren(id)
        notifyChanged()
    }

    private fun toItem(e: FolderEntity): FolderItem {
        val name = runCatching { cryptoManager.decrypt(e.nameEncrypted, e.nameIv) }
            .getOrDefault("文件夹 #${e.id}")
        return FolderItem(
            id = e.id,
            scope = FolderScope.fromCode(e.scope),
            parentId = e.parentId,
            name = name,
            createdAt = e.createdAt,
            updatedAt = e.updatedAt
        )
    }
}
