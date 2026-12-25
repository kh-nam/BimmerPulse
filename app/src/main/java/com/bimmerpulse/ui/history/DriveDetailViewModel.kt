package com.bimmerpulse.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.drive.DriveCharts
import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.DriveStore
import com.bimmerpulse.data.drive.buildDriveCharts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class DriveDetailUiState(
    /** The drive; null until the store has listed it. */
    val drive: DriveInfo? = null,
    val loading: Boolean = true,
    /** Null while loading or when loading failed. */
    val charts: DriveCharts? = null,
    /** The touched time, 0..charts.durationMs; null = nothing touched. */
    val selectedElapsedMs: Long? = null,
    val exporting: Boolean = false,
    val exportedFile: File? = null,
    /** The drive does not exist any more (deleted here or elsewhere): the screen should close. */
    val deleted: Boolean = false,
    val error: String? = null
)

/**
 * The charts of one drive.
 *
 * @param export writes the given drives to a shareable file.
 * @param computeDispatcher where samples are read and decoded; tests pass a test dispatcher.
 */
class DriveDetailViewModel(
    private val store: DriveStore,
    private val driveId: Long,
    private val export: suspend (List<DriveInfo>) -> File,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private val _uiState = MutableStateFlow(DriveDetailUiState())
    val uiState: StateFlow<DriveDetailUiState> = _uiState.asStateFlow()

    /** The sample count the current charts were built for; a drive being recorded grows. */
    private var loadedCount: Int? = null

    init {
        viewModelScope.launch {
            try {
                store.drives.collectLatest { drives ->
                    val drive = drives.firstOrNull { it.id == driveId }
                    if (drive == null) {
                        _uiState.update { it.copy(loading = false, deleted = true) }
                    } else {
                        _uiState.update { it.copy(drive = drive) }
                        if (loadedCount != drive.sampleCount) load(drive.sampleCount)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(loading = false, charts = null, error = "Could not read the drive: ${e.message}") }
            }
        }
    }

    private suspend fun load(sampleCount: Int) {
        try {
            val charts = withContext(computeDispatcher) { buildDriveCharts(store.samples(driveId)) }
            loadedCount = sampleCount
            _uiState.update {
                it.copy(
                    loading = false,
                    charts = charts,
                    selectedElapsedMs = it.selectedElapsedMs?.coerceIn(0, charts.durationMs),
                    error = null
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _uiState.update { it.copy(loading = false, charts = null, error = "Could not read the drive: ${e.message}") }
        }
    }

    /** Selects a time; values outside 0..duration are clamped into it. Does nothing without charts. */
    fun select(elapsedMs: Long) {
        _uiState.update { state ->
            val charts = state.charts ?: return@update state
            state.copy(selectedElapsedMs = elapsedMs.coerceIn(0, charts.durationMs))
        }
    }

    fun clearSelection() {
        _uiState.update { it.copy(selectedElapsedMs = null) }
    }

    /** Exports this drive as CSV; does nothing while an export runs. */
    fun exportDrive() {
        val state = _uiState.value
        val drive = state.drive ?: return
        if (state.exporting) return
        _uiState.update { it.copy(exporting = true, error = null) }
        viewModelScope.launch {
            try {
                val file = export(listOf(drive))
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

    fun onShared() {
        _uiState.update { it.copy(exportedFile = null) }
    }

    /** Deletes this drive (the screen has asked for confirmation); [DriveDetailUiState.deleted] when done. */
    fun deleteDrive() {
        _uiState.update { it.copy(error = null) }
        viewModelScope.launch {
            try {
                store.delete(setOf(driveId))
                _uiState.update { it.copy(deleted = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(error = "Delete failed: ${e.message}") }
            }
        }
    }
}
