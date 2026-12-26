package com.bimmerpulse.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.data.drive.DriveCharts
import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.DriveLocation
import com.bimmerpulse.data.drive.DriveStore
import com.bimmerpulse.data.drive.buildDriveCharts
import com.bimmerpulse.data.drive.headingAt
import com.bimmerpulse.data.drive.locationAt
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
import kotlin.math.roundToLong

data class DriveDetailUiState(
    /** The drive; null until the store has listed it. */
    val drive: DriveInfo? = null,
    val loading: Boolean = true,
    /** Null while loading or when loading failed. */
    val charts: DriveCharts? = null,
    /** The touched time, 0..charts.durationMs; null = nothing touched. */
    val selectedElapsedMs: Long? = null,
    /** The zoomed time range, in elapsed ms; both null = the whole drive is shown. */
    val zoomStartMs: Long? = null,
    val zoomEndMs: Long? = null,
    val exporting: Boolean = false,
    val exportedFile: File? = null,
    /** The drive does not exist any more (deleted here or elsewhere): the screen should close. */
    val deleted: Boolean = false,
    val error: String? = null,
    /** The recorded positions of the drive, in time order; empty if it has none. */
    val locations: List<DriveLocation> = emptyList()
) {
    /** The position at the touched time (see locationAt); null if nothing is touched or there is no position. */
    val selectedLocation: DriveLocation?
        get() {
            val start = drive?.startedAtMs ?: return null
            val selected = selectedElapsedMs ?: return null
            return locationAt(locations, start + selected)
        }

    /** The direction of travel at the touched time (see headingAt); null if unknown or nothing is touched. */
    val selectedHeading: Float?
        get() {
            val start = drive?.startedAtMs ?: return null
            val selected = selectedElapsedMs ?: return null
            return headingAt(locations, start + selected)
        }

    /** Start of the time range the charts show; 0 when the whole drive is shown. */
    val visibleStartMs: Long get() = zoomStartMs ?: 0L

    /** End of the time range the charts show; the drive's duration when the whole drive is shown. */
    val visibleEndMs: Long get() = zoomEndMs ?: (charts?.durationMs ?: 0L)

    /** A part of the drive is shown, not all of it. */
    val zoomed: Boolean get() = zoomStartMs != null
}

/** The shortest time range the charts can be zoomed in to (or the whole drive when it is shorter). */
const val MIN_VISIBLE_MS = 10_000L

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

    /** The location count the current locations were read for; positions can be added without samples. */
    private var loadedLocationCount: Int? = null

    init {
        viewModelScope.launch {
            try {
                store.drives.collectLatest { drives ->
                    val drive = drives.firstOrNull { it.id == driveId }
                    if (drive == null) {
                        _uiState.update { it.copy(loading = false, deleted = true) }
                    } else {
                        _uiState.update { it.copy(drive = drive) }
                        if (loadedCount != drive.sampleCount) {
                            load(drive.sampleCount, drive.locationCount)
                        } else if (loadedLocationCount != drive.locationCount) {
                            val locations = readLocations()
                            loadedLocationCount = drive.locationCount
                            _uiState.update { it.copy(locations = locations) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(loading = false, charts = null, error = "Could not read the drive: ${e.message}") }
            }
        }
    }

    /** Positions are optional: failing to read them must not hide the charts. */
    private suspend fun readLocations(): List<DriveLocation> = try {
        store.locations(driveId)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    private suspend fun load(sampleCount: Int, locationCount: Int) {
        try {
            val charts = withContext(computeDispatcher) { buildDriveCharts(store.samples(driveId)) }
            val locations = readLocations()
            loadedCount = sampleCount
            loadedLocationCount = locationCount
            _uiState.update {
                it.copy(
                    loading = false,
                    charts = charts,
                    locations = locations,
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

    /**
     * Zooms in (factor above 1) or out (below 1) around [focusMs], which keeps its place in the shown range.
     * Does nothing without charts or for a factor that is not a positive number.
     */
    fun zoom(factor: Double, focusMs: Long) {
        if (!factor.isFinite() || factor <= 0.0) return
        _uiState.update { state ->
            val duration = state.charts?.durationMs ?: return@update state
            if (duration <= MIN_VISIBLE_MS) return@update state
            val start = state.visibleStartMs
            val length = state.visibleEndMs - start
            val newLength = (length / factor).roundToLong().coerceIn(MIN_VISIBLE_MS, duration)
            val focus = focusMs.coerceIn(start, start + length)
            val relative = (focus - start).toDouble() / length
            val newStart = (focus - (relative * newLength).roundToLong()).coerceIn(0, duration - newLength)
            state.withRange(newStart, newStart + newLength, duration)
        }
    }

    /** Moves the shown range by [deltaMs] (positive = later), keeping its length; does nothing unless zoomed. */
    fun pan(deltaMs: Long) {
        _uiState.update { state ->
            val duration = state.charts?.durationMs ?: return@update state
            if (!state.zoomed) return@update state
            val start = state.visibleStartMs
            val length = state.visibleEndMs - start
            val maxStart = duration - length
            // Compared before adding, so that a huge delta cannot overflow.
            val newStart = when {
                deltaMs > maxStart - start -> maxStart
                deltaMs < -start -> 0L
                else -> start + deltaMs
            }
            state.withRange(newStart, newStart + length, duration)
        }
    }

    /** Shows the whole drive again. */
    fun resetZoom() {
        _uiState.update { it.copy(zoomStartMs = null, zoomEndMs = null) }
    }

    /** Shows [startMs]..[endMs] (put back after a rotation); clamped into the drive. Does nothing without charts. */
    fun showRange(startMs: Long, endMs: Long) {
        _uiState.update { state ->
            val duration = state.charts?.durationMs ?: return@update state
            var low = minOf(startMs, endMs).coerceIn(0, duration)
            var high = maxOf(startMs, endMs).coerceIn(0, duration)
            val minLength = minOf(MIN_VISIBLE_MS, duration)
            if (high - low < minLength) {
                high = low + minLength
                if (high > duration) {
                    high = duration
                    low = duration - minLength
                }
            }
            state.withRange(low, high, duration)
        }
    }

    /** The shown range; the whole drive is stored as no range, so that it follows a drive that grows. */
    private fun DriveDetailUiState.withRange(start: Long, end: Long, duration: Long): DriveDetailUiState =
        if (start <= 0 && end >= duration) copy(zoomStartMs = null, zoomEndMs = null)
        else copy(zoomStartMs = start, zoomEndMs = end)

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
