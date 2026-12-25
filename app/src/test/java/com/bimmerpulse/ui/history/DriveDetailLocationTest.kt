package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.DriveLocation
import com.bimmerpulse.data.drive.DriveSample
import com.bimmerpulse.data.drive.InMemoryDriveStore
import com.bimmerpulse.data.drive.MAX_LOCATION_GAP_MS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DriveDetailLocationTest {

    private val store = InMemoryDriveStore()
    private val startMs = 5_000_000L

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun rpm(offsetMs: Long, rpm: Int): DriveSample {
        val raw = rpm * 4
        return DriveSample(startMs + offsetMs, "010C", listOf(raw / 256, raw % 256))
    }

    private fun samples(durationMs: Long = 100_000) =
        listOf(rpm(0, 800), rpm(durationMs / 2, 2000), rpm(durationMs, 1500))

    private fun loc(offsetMs: Long) = DriveLocation(startMs + offsetMs, 37.0 + offsetMs / 1e6, 127.0)

    private val track = listOf(loc(0), loc(20_000), loc(40_000), loc(60_000))

    private fun viewModel(driveId: Long) =
        DriveDetailViewModel(store, driveId, { File("drive.csv") }, UnconfinedTestDispatcher())

    private fun loaded(locations: List<DriveLocation> = track): DriveDetailViewModel {
        val drive = store.seed(startMs, samples())
        store.seedLocations(drive.id, locations)
        return viewModel(drive.id)
    }

    private val DriveDetailViewModel.state get() = uiState.value

    @Test
    fun the_locations_of_the_drive_are_loaded_in_time_order() = runTest {
        val vm = loaded()

        assertEquals(track, vm.state.locations)
        assertNotNull(vm.state.charts)
    }

    @Test
    fun a_drive_without_locations_has_empty_locations_and_normal_charts() = runTest {
        val vm = loaded(emptyList())

        assertTrue(vm.state.locations.isEmpty())
        assertNotNull(vm.state.charts)
        assertEquals(100_000L, vm.state.charts!!.durationMs)
        assertNull(vm.state.selectedLocation)
    }

    @Test
    fun nothing_touched_gives_no_selected_location() = runTest {
        val vm = loaded()

        assertNull(vm.state.selectedElapsedMs)
        assertNull(vm.state.selectedLocation)
    }

    @Test
    fun touching_a_time_selects_the_location_at_that_time() = runTest {
        val vm = loaded()

        vm.select(20_000)
        assertEquals(loc(20_000), vm.state.selectedLocation)

        vm.select(35_000)
        assertEquals(loc(20_000), vm.state.selectedLocation)

        vm.select(59_999)
        assertEquals(loc(40_000), vm.state.selectedLocation)
    }

    @Test
    fun a_touch_before_the_first_location_selects_none() = runTest {
        val vm = loaded(listOf(loc(10_000), loc(20_000)))

        vm.select(5_000)

        assertNull(vm.state.selectedLocation)
    }

    @Test
    fun a_touch_too_long_after_the_last_location_selects_none() = runTest {
        val drive = store.seed(startMs, samples(200_000))
        store.seedLocations(drive.id, listOf(loc(0)))
        val vm = viewModel(drive.id)

        vm.select(MAX_LOCATION_GAP_MS)
        assertEquals(loc(0), vm.state.selectedLocation)

        vm.select(MAX_LOCATION_GAP_MS + 1)
        assertNull(vm.state.selectedLocation)
    }

    @Test
    fun clearing_the_selection_clears_the_selected_location() = runTest {
        val vm = loaded()
        vm.select(20_000)
        assertNotNull(vm.state.selectedLocation)

        vm.clearSelection()

        assertNull(vm.state.selectedLocation)
    }

    @Test
    fun zooming_and_panning_do_not_change_the_selected_location() = runTest {
        val vm = loaded()
        vm.select(40_000)
        val expected = vm.state.selectedLocation
        assertNotNull(expected)

        vm.zoom(4.0, 10_000)
        assertEquals(expected, vm.state.selectedLocation)
        vm.pan(5_000)
        assertEquals(expected, vm.state.selectedLocation)
        vm.showRange(0, 30_000)
        assertEquals(expected, vm.state.selectedLocation)
        vm.resetZoom()
        assertEquals(expected, vm.state.selectedLocation)
    }

    @Test
    fun selecting_the_same_time_again_gives_the_same_location() = runTest {
        val vm = loaded()
        vm.select(45_000)
        val first = vm.state.selectedLocation

        vm.select(45_000)

        assertNotNull(first)
        assertEquals(first, vm.state.selectedLocation)
    }

    @Test
    fun charts_load_when_loading_locations_fails() = runTest {
        val drive = store.seed(startMs, samples())
        store.seedLocations(drive.id, track)
        store.failLocations = true

        val vm = viewModel(drive.id)

        assertNotNull(vm.state.charts)
        assertEquals(100_000L, vm.state.charts!!.durationMs)
        assertTrue(vm.state.locations.isEmpty())

        vm.select(20_000)
        assertNull(vm.state.selectedLocation)
    }
}
