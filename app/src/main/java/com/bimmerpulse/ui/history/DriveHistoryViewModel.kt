package com.bimmerpulse.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.DriveStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class DriveHistoryUiState(
    /** Newest first. */
    val drives: List<DriveInfo> = emptyList(),
    /** Ids of the selected drives; only ids that are in [drives]. */
    val selected: Set<Long> = emptySet(),
    val exporting: Boolean = false,
    /** A finished export waiting to be shared; cleared with [DriveHistoryViewModel.onShared]. */
    val exportedFile: File? = null,
    /** What went wrong, for the user; null = nothing. */
    val error: String? = null
)

/**
 * The drive history list: selection, deletion and export.
 *
 * @param export writes the given drives (in list order) to a shareable file.
 */
class DriveHistoryViewModel(
    private val store: DriveStore,
    private val export: suspend (List<DriveInfo>) -> File
) : ViewModel() {

    private val _uiState = MutableStateFlow(DriveHistoryUiState())
    val uiState: StateFlow<DriveHistoryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                store.drives.collect { drives ->
                    val ids = drives.mapTo(mutableSetOf()) { it.id }
                    _uiState.update { it.copy(drives = drives, selected = it.selected.intersect(ids)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // This view model is created with the app's screen: a broken database must not end the app.
                _uiState.update {
                    it.copy(drives = emptyList(), selected = emptySet(), error = "Could not read the drives: ${e.message}")
                }
            }
        }
    }

    fun toggle(id: Long) {
        _uiState.update { state ->
            if (state.drives.none { it.id == id }) state
            else state.copy(selected = if (id in state.selected) state.selected - id else state.selected + id)
        }
    }

    fun selectAll() {
        _uiState.update { state -> state.copy(selected = state.drives.mapTo(mutableSetOf()) { it.id }) }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selected = emptySet()) }
    }

    /** Deletes the selected drives (the screen has asked for confirmation before). */
    fun deleteSelected() {
        val selected = _uiState.value.selected
        if (selected.isEmpty()) return
        _uiState.update { it.copy(error = null) }
        viewModelScope.launch {
            try {
                store.delete(selected)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Delete failed: ${e.message}") }
            }
        }
    }

    /** Exports the selected drives; does nothing without a selection or while an export runs. */
    fun exportSelected() {
        val state = _uiState.value
        val drives = state.drives.filter { it.id in state.selected }
        if (state.exporting || drives.isEmpty()) return
        _uiState.update { it.copy(exporting = true, error = null) }
        viewModelScope.launch {
            try {
                val file = export(drives)
                _uiState.update { it.copy(exportedFile = file) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Export failed: ${e.message}") }
            } finally {
                _uiState.update { it.copy(exporting = false) }
            }
        }
    }

    /** The exported file was handed to the share sheet. */
    fun onShared() {
        _uiState.update { it.copy(exportedFile = null) }
    }
}
