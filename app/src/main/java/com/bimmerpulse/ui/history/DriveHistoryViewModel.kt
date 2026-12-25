package com.bimmerpulse.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.DriveStore
import com.bimmerpulse.data.drive.drivenKm
import com.bimmerpulse.domain.model.ObdCommand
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
    /** Select mode: the list shows checkboxes and bulk actions instead of opening a drive on a tap. */
    val selecting: Boolean = false,
    /** Distance driven by drive id; a drive without one is missing. */
    val distancesKm: Map<Long, Double> = emptyMap(),
    val exporting: Boolean = false,
    /** A finished export waiting to be shared; cleared with [DriveHistoryViewModel.onShared]. */
    val exportedFile: File? = null,
    /** What went wrong, for the user; null = nothing. */
    val error: String? = null
)

/**
 * The drive history list: distances, selection, deletion and export.
 *
 * @param export writes the given drives (in list order) to a shareable file.
 */
class DriveHistoryViewModel(
    private val store: DriveStore,
    private val export: suspend (List<DriveInfo>) -> File
) : ViewModel() {

    private val _uiState = MutableStateFlow(DriveHistoryUiState())
    val uiState: StateFlow<DriveHistoryUiState> = _uiState.asStateFlow()

    /** By drive id, what was last worked out and the sample count it was for: a drive being recorded grows. */
    private val distances = mutableMapOf<Long, Pair<Int, Double?>>()

    init {
        viewModelScope.launch {
            try {
                store.drives.collect { drives ->
                    val ids = drives.mapTo(mutableSetOf()) { it.id }
                    _uiState.update {
                        it.copy(
                            drives = drives,
                            selected = it.selected.intersect(ids),
                            // Nothing left to select: leave select mode.
                            selecting = it.selecting && drives.isNotEmpty(),
                            distancesKm = it.distancesKm.filterKeys(ids::contains)
                        )
                    }
                    updateDistances(drives)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // This view model is created with the app's screen: a broken database must not end the app.
                _uiState.update {
                    it.copy(drives = emptyList(), selected = emptySet(), selecting = false, error = "Could not read the drives: ${e.message}")
                }
            }
        }
    }

    private suspend fun updateDistances(drives: List<DriveInfo>) {
        distances.keys.retainAll(drives.mapTo(mutableSetOf()) { it.id })
        for (drive in drives) {
            if (distances[drive.id]?.first == drive.sampleCount) continue
            val km = try {
                drivenKm(store.samples(drive.id, ObdCommand.ODOMETER.code))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null // this drive just has no distance
            }
            distances[drive.id] = drive.sampleCount to km
        }
        val known = distances.entries.mapNotNull { (id, value) -> value.second?.let { id to it } }.toMap()
        _uiState.update { it.copy(distancesKm = known) }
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

    /** Enters select mode with nothing selected; does nothing while there are no drives. */
    fun startSelecting() {
        _uiState.update { if (it.drives.isEmpty()) it else it.copy(selecting = true, selected = emptySet()) }
    }

    /** Leaves select mode and clears the selection. */
    fun stopSelecting() {
        _uiState.update { it.copy(selecting = false, selected = emptySet()) }
    }

    /** Exports one drive (from its row menu); does nothing for an unknown id or while an export runs. */
    fun exportDrive(id: Long) {
        val drive = _uiState.value.drives.firstOrNull { it.id == id } ?: return
        runExport(listOf(drive))
    }

    /** Deletes one drive (the screen has asked for confirmation); unknown ids are ignored. */
    fun deleteDrive(id: Long) {
        if (_uiState.value.drives.none { it.id == id }) return
        delete(setOf(id))
    }

    /** Deletes the selected drives (the screen has asked for confirmation before). */
    fun deleteSelected() {
        val selected = _uiState.value.selected
        if (selected.isEmpty()) return
        delete(selected)
    }

    private fun delete(ids: Set<Long>) {
        _uiState.update { it.copy(error = null) }
        viewModelScope.launch {
            try {
                store.delete(ids)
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
        runExport(state.drives.filter { it.id in state.selected })
    }

    private fun runExport(drives: List<DriveInfo>) {
        if (_uiState.value.exporting || drives.isEmpty()) return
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
