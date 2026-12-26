package org.windsandroidapp.project.ui.note

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.data.db.NoteEntity
import org.windsandroidapp.project.data.repository.FolderItem
import org.windsandroidapp.project.data.repository.FolderScope
import org.windsandroidapp.project.data.repository.FolderTreeHelper

data class DecryptedNoteDetail(
    val entity: NoteEntity,
    val content: String
)

class NoteViewModel(application: Application) : AndroidViewModel(application) {

    private val container = ShieldApp.from(application)
    private val repository = container.noteRepository
    private val folderRepository = container.folderRepository

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _notes = MutableStateFlow<List<NoteEntity>>(emptyList())
    val notes: StateFlow<List<NoteEntity>> = _notes.asStateFlow()

    private val _allFolders = MutableStateFlow<List<FolderItem>>(emptyList())
    val allFolders: StateFlow<List<FolderItem>> = _allFolders.asStateFlow()

    private val _currentFolderId = MutableStateFlow<Long?>(null)
    val currentFolderId: StateFlow<Long?> = _currentFolderId.asStateFlow()

    private val _visibleFolders = MutableStateFlow<List<FolderItem>>(emptyList())
    val visibleFolders: StateFlow<List<FolderItem>> = _visibleFolders.asStateFlow()

    private val _breadcrumbs = MutableStateFlow<List<FolderItem>>(emptyList())
    val breadcrumbs: StateFlow<List<FolderItem>> = _breadcrumbs.asStateFlow()

    private val _folderCounts = MutableStateFlow<Map<Long, Int>>(emptyMap())
    val folderCounts: StateFlow<Map<Long, Int>> = _folderCounts.asStateFlow()

    private var cachedAllNotes: List<NoteEntity> = emptyList()

    private val _selectedDetail = MutableStateFlow<DecryptedNoteDetail?>(null)
    val selectedDetail: StateFlow<DecryptedNoteDetail?> = _selectedDetail.asStateFlow()

    init {
        viewModelScope.launch {
            repository.version.collect {
                loadNotes()
            }
        }
        viewModelScope.launch {
            folderRepository.version.collect {
                loadFoldersAndRefresh()
            }
        }
    }

    private fun loadFoldersAndRefresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _allFolders.value = folderRepository.getFolders(FolderScope.NOTE)
            val cur = _currentFolderId.value
            if (cur != null && _allFolders.value.none { it.id == cur }) {
                _currentFolderId.value = null
            }
            applyFolderView()
        }
    }

    private fun loadNotes() {
        viewModelScope.launch(Dispatchers.IO) {
            cachedAllNotes = repository.getAllNotes()
            applyFolderView()
        }
    }

    private fun applyFolderView() {
        val q = _searchQuery.value.trim()
        val curFolder = _currentFolderId.value
        val folders = _allFolders.value

        _breadcrumbs.value = FolderTreeHelper.buildBreadcrumbs(folders, curFolder)
        _visibleFolders.value = if (q.isEmpty()) {
            folders.filter { it.parentId == curFolder }.sortedBy { it.name.lowercase() }
        } else {
            emptyList()
        }

        val counts = mutableMapOf<Long, Int>()
        for (f in folders) {
            val childFolders = folders.count { it.parentId == f.id }
            val childItems = cachedAllNotes.count { it.folderId == f.id }
            counts[f.id] = childFolders + childItems
        }
        _folderCounts.value = counts

        _notes.value = if (q.isEmpty()) {
            cachedAllNotes.filter { it.folderId == curFolder }
        } else {
            repository.searchNotes(q)
        }
    }

    fun openFolder(folderId: Long?) {
        _currentFolderId.value = folderId
        viewModelScope.launch(Dispatchers.IO) { applyFolderView() }
    }

    fun navigateUpFolder(): Boolean {
        val cur = _currentFolderId.value ?: return false
        val parent = _allFolders.value.firstOrNull { it.id == cur }?.parentId
        openFolder(parent)
        return true
    }

    fun createFolder(name: String, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching {
                folderRepository.createFolder(FolderScope.NOTE, name, _currentFolderId.value)
                Unit
            }
            launch(Dispatchers.Main) { onDone(res) }
        }
    }

    fun renameFolder(id: Long, newName: String, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching { folderRepository.renameFolder(id, newName) }
            launch(Dispatchers.Main) { onDone(res) }
        }
    }

    fun deleteFolder(id: Long, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val parent = _allFolders.value.firstOrNull { it.id == id }?.parentId
            folderRepository.deleteFolder(id)
            if (_currentFolderId.value == id) {
                _currentFolderId.value = parent
            }
            repository.notifyChanged()
            launch(Dispatchers.Main) { onDone() }
        }
    }

    fun moveNoteToFolder(noteId: Long, folderId: Long?, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.moveToFolder(noteId, folderId)
            launch(Dispatchers.Main) { onDone() }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        viewModelScope.launch(Dispatchers.IO) { applyFolderView() }
    }

    fun setSearchActive(active: Boolean) {
        _isSearchActive.value = active
        if (!active) {
            _searchQuery.value = ""
            viewModelScope.launch(Dispatchers.IO) { applyFolderView() }
        }
    }

    fun loadNoteDetail(id: Long) {
        if (id <= 0L) return
        viewModelScope.launch(Dispatchers.IO) {
            val entity = repository.getNoteById(id)
            _selectedDetail.value = entity?.let {
                DecryptedNoteDetail(it, runCatching { repository.decryptContent(it) }.getOrDefault(""))
            }
        }
    }

    fun clearSelection() {
        _selectedDetail.value = null
    }

    fun createNote(title: String, content: String, folderId: Long? = null, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.createNote(title.trim(), content, folderId)
            launch(Dispatchers.Main) { onDone() }
        }
    }

    fun updateNote(id: Long, title: String, content: String, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updateNote(id, title.trim(), content)
            launch(Dispatchers.Main) { onDone() }
        }
    }

    fun deleteNote(id: Long, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deleteNote(id)
            _selectedDetail.value = null
            launch(Dispatchers.Main) { onDone() }
        }
    }
}
