package org.windsandroidapp.project.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderTreeHelperTest {

    private fun folder(id: Long, name: String, parentId: Long? = null) = FolderItem(
        id = id,
        scope = FolderScope.VAULT,
        parentId = parentId,
        name = name,
        createdAt = 0L,
        updatedAt = 0L
    )

    @Test
    fun `breadcrumbs return empty for root and ordered chain for nested folders`() {
        val folders = listOf(
            folder(1, "工作"),
            folder(2, "合同", parentId = 1),
            folder(3, "2026", parentId = 2)
        )

        assertTrue(FolderTreeHelper.buildBreadcrumbs(folders, null).isEmpty())
        val chain = FolderTreeHelper.buildBreadcrumbs(folders, 3L)
        assertEquals(listOf("工作", "合同", "2026"), chain.map { it.name })
    }

    @Test
    fun `breadcrumbs guard against cyclic parent references`() {
        val cyclic = listOf(
            folder(1, "A", parentId = 2),
            folder(2, "B", parentId = 1)
        )
        val chain = FolderTreeHelper.buildBreadcrumbs(cyclic, 1L)
        assertEquals(2, chain.size)
    }

    @Test
    fun `buildMoveOptions formats nested paths in sorted DFS order`() {
        val folders = listOf(
            folder(1, "生活"),
            folder(2, "工作"),
            folder(3, "证件", parentId = 1),
            folder(4, "发票", parentId = 2)
        )

        val options = FolderTreeHelper.buildMoveOptions(folders, rootLabel = "根目录")
        assertEquals(null, options[0].folderId)
        assertEquals("根目录", options[0].displayPath)
        assertTrue(options.any { it.folderId == 3L && it.displayPath == "生活 / 证件" && it.depth == 2 })
        assertTrue(options.any { it.folderId == 4L && it.displayPath == "工作 / 发票" && it.depth == 2 })
    }

    @Test
    fun `collectSubtreeIds gathers root and all descendants`() {
        val folders = listOf(
            folder(1, "工作"),
            folder(2, "合同", parentId = 1),
            folder(3, "2026", parentId = 2),
            folder(4, "生活")
        )
        assertEquals(setOf(1L, 2L, 3L), FolderTreeHelper.collectSubtreeIds(folders, 1L))
        assertEquals(setOf(4L), FolderTreeHelper.collectSubtreeIds(folders, 4L))

        val paths = FolderTreeHelper.buildPathMap(folders)
        assertEquals("工作 / 合同 / 2026", paths[3L])
    }
}
