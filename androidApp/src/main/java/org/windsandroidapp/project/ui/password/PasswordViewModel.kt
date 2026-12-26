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

data class DecryptedPasswordDetail(
    val entity: PasswordEntity,
    val password: String,
    val notes: String?
)

class PasswordViewModel(application: Application) : AndroidViewModel(application) {

    private val container = ShieldApp.from(application)
    private val repository = container.passwordRepository
    private val configRepository = container.configRepository

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _passwords = MutableStateFlow<List<PasswordEntity>>(emptyList())
    val passwords: StateFlow<List<PasswordEntity>> = _passwords.asStateFlow()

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
            configRepository.version.collect {
                viewModelScope.launch(Dispatchers.IO) {
                    _requireAuthForDetail.value = configRepository.isRequireAuthForPasswordDetail()
                }
            }
        }
    }

    private fun loadPasswords() {
        viewModelScope.launch(Dispatchers.IO) {
            val query = _searchQuery.value
            val results = if (query.isBlank()) {
                repository.getAllPasswords()
            } else {
                repository.searchPasswords(query)
            }
            _passwords.value = results
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        loadPasswords()
    }

    fun setSearchActive(active: Boolean) {
        _isSearchActive.value = active
        if (!active) {
            _searchQuery.value = ""
            loadPasswords()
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
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.createPassword(title.trim(), username.trim(), password, website.trim(), notes?.trim())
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
