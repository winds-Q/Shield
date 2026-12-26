package org.windsandroidapp.project.ui.password

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.windsandroidapp.project.ShieldApp
import org.windsandroidapp.project.data.db.PasswordEntity
import org.windsandroidapp.project.data.repository.FolderItem
import org.windsandroidapp.project.data.repository.FolderScope
import org.windsandroidapp.project.data.repository.FolderTreeHelper

data class DecryptedPasswordDetail(
    val entity: PasswordEntity,
    val password: String,
    val notes: String?
)

class PasswordViewModel(application: Application) : AndroidViewModel(application) {

    private val container = ShieldApp.from(application)
    private val repository = container.passwordRepository
    private val folderRepository = container.folderRepository
    private val configRepository = container.configRepository

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _passwords = MutableStateFlow<List<PasswordEntity>>(emptyList())
    val passwords: StateFlow<List<PasswordEntity>> = _passwords.asStateFlow()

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

    private var cachedAllPasswords: List<PasswordEntity> = emptyList()

    private val _selectedDetail = MutableStateFlow<DecryptedPasswordDetail?>(null)
    val selectedDetail: StateFlow<DecryptedPasswordDetail?> = _selectedDetail.asStateFlow()

    private val _requireAuthForDetail = MutableStateFlow(false)
    val requireAuthForDetail: StateFlow<Boolean> = _requireAuthForDetail.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            _requireAuthForDetail.value = configRepository.isRequireAuthForPasswordDetail()
        }
        viewModelScope.launch {
            repository.version.collect {
                loadPasswords()
            }
        }
        viewModelScope.launch {
            folderRepository.version.collect {
                loadFoldersAndRefresh()
            }
        }
        viewModelScope.launch {
            configRepository.version.collect {
                viewModelScope.launch(Dispatchers.IO) {
                    _requireAuthForDetail.value = configRepository.isRequireAuthForPasswordDetail()
                }
            }
        }
    }

    private fun loadFoldersAndRefresh() {
        viewModelScope.launch(Dispatchers.IO) {
            _allFolders.value = folderRepository.getFolders(FolderScope.PASSWORD)
            val cur = _currentFolderId.value
            if (cur != null && _allFolders.value.none { it.id == cur }) {
                _currentFolderId.value = null
            }
            applyFolderView()
        }
    }

    private fun loadPasswords() {
        viewModelScope.launch(Dispatchers.IO) {
            cachedAllPasswords = repository.getAllPasswords()
            applyFolderView()
        }
    }

    private fun applyFolderView() {
        val query = _searchQuery.value.trim()
        val curFolder = _currentFolderId.value
        val folders = _allFolders.value

        _breadcrumbs.value = FolderTreeHelper.buildBreadcrumbs(folders, curFolder)
        _visibleFolders.value = if (query.isEmpty()) {
            folders.filter { it.parentId == curFolder }.sortedBy { it.name.lowercase() }
        } else {
            emptyList()
        }

        val counts = mutableMapOf<Long, Int>()
        for (f in folders) {
            val childFolders = folders.count { it.parentId == f.id }
            val childItems = cachedAllPasswords.count { it.folderId == f.id }
            counts[f.id] = childFolders + childItems
        }
        _folderCounts.value = counts

        _passwords.value = if (query.isEmpty()) {
            cachedAllPasswords.filter { it.folderId == curFolder }
        } else {
            repository.searchPasswords(query)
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
                folderRepository.createFolder(FolderScope.PASSWORD, name, _currentFolderId.value)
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

    fun movePasswordToFolder(passwordId: Long, folderId: Long?, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.moveToFolder(passwordId, folderId)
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

    fun loadDetail(id: Long) {
        if (id <= 0L) return
        viewModelScope.launch(Dispatchers.IO) {
            val entity = repository.getPasswordById(id)
            if (entity != null) {
                val pw = runCatching { repository.decryptPassword(entity) }.getOrDefault("")
                val notes = runCatching { repository.decryptNotes(entity) }.getOrNull()
                _selectedDetail.value = DecryptedPasswordDetail(entity, pw, notes)
            } else {
                _selectedDetail.value = null
            }
        }
    }

    fun clearSelection() {
        _selectedDetail.value = null
    }

    fun createPassword(
        title: String,
        username: String,
        password: String,
        website: String,
        notes: String?,
        folderId: Long? = null,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.createPassword(title.trim(), username.trim(), password, website.trim(), notes?.trim(), folderId)
            launch(Dispatchers.Main) { onDone() }
        }
    }

    fun updatePassword(
        id: Long,
        title: String,
        username: String,
        password: String,
        website: String,
        notes: String?,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.updatePassword(id, title.trim(), username.trim(), password, website.trim(), notes?.trim())
            launch(Dispatchers.Main) { onDone() }
        }
    }

    fun deletePassword(id: Long, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.deletePassword(id)
            _selectedDetail.value = null
            launch(Dispatchers.Main) { onDone() }
        }
    }

    fun copySecretToClipboard(label: String, secret: String) {
        container.clipboardHelper.copySecret(label, secret, autoClearMs = 15_000L)
    }
}
