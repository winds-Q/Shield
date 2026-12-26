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

data class DecryptedNoteDetail(
    val entity: NoteEntity,
    val content: String
)

class NoteViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = ShieldApp.from(application).noteRepository

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isSearchActive = MutableStateFlow(false)
    val isSearchActive: StateFlow<Boolean> = _isSearchActive.asStateFlow()

    private val _notes = MutableStateFlow<List<NoteEntity>>(emptyList())
    val notes: StateFlow<List<NoteEntity>> = _notes.asStateFlow()

    private val _selectedDetail = MutableStateFlow<DecryptedNoteDetail?>(null)
    val selectedDetail: StateFlow<DecryptedNoteDetail?> = _selectedDetail.asStateFlow()

    init {
        viewModelScope.launch {
            repository.version.collect {
                loadNotes()
            }
        }
    }

    private fun loadNotes() {
        viewModelScope.launch(Dispatchers.IO) {
            val q = _searchQuery.value
            _notes.value = if (q.isBlank()) repository.getAllNotes() else repository.searchNotes(q)
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
        loadNotes()
    }

    fun setSearchActive(active: Boolean) {
        _isSearchActive.value = active
        if (!active) {
            _searchQuery.value = ""
            loadNotes()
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

    fun createNote(title: String, content: String, onDone: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            repository.createNote(title.trim(), content)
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
