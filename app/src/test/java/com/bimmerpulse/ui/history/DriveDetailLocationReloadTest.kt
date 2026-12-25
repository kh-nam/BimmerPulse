package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.DriveLocation
import com.bimmerpulse.data.drive.DriveSample
import com.bimmerpulse.data.drive.InMemoryDriveStore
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
class DriveDetailLocationReloadTest {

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

    private val samples = listOf(rpm(0, 800), rpm(50_000, 2000), rpm(100_000, 1500))

    private fun loc(offsetMs: Long) = DriveLocation(startMs + offsetMs, 37.0 + offsetMs / 1e6, 127.0)

    private fun viewModel(driveId: Long) =
        DriveDetailViewModel(store, driveId, { File("drive.csv") }, UnconfinedTestDispatcher())

    private val DriveDetailViewModel.state get() = uiState.value

    /** A drive being recorded: its samples are in the store, its locations not yet. */
    private suspend fun openDrive(): Pair<Long, DriveDetailViewModel> {
        val id = store.createDrive(startMs, "OBDLink", false)
        store.append(id, samples)
        val vm = viewModel(id)
        assertNotNull(vm.state.charts)
        return id to vm
    }

    @Test
    fun locations_added_to_an_open_drive_show_up_without_reopening() = runTest {
        val (id, vm) = openDrive()
        assertTrue(vm.state.locations.isEmpty())
        val sampleCount = vm.state.drive!!.sampleCount

        val added = listOf(loc(0), loc(20_000), loc(40_000))
        store.appendLocations(id, added)

        assertEquals(sampleCount, store.all.single().sampleCount)
        assertEquals(added, vm.state.locations)
    }

    @Test
    fun locations_added_in_several_batches_are_all_shown_in_time_order() = runTest {
        val (id, vm) = openDrive()

        store.appendLocations(id, listOf(loc(0), loc(10_000)))
        assertEquals(listOf(loc(0), loc(10_000)), vm.state.locations)

        store.appendLocations(id, listOf(loc(20_000), loc(30_000)))
        assertEquals(listOf(loc(0), loc(10_000), loc(20_000), loc(30_000)), vm.state.locations)
    }

    @Test
    fun locations_added_to_a_drive_that_already_had_some_are_added_to_them() = runTest {
        val id = store.createDrive(startMs, "OBDLink", false)
        store.append(id, samples)
        store.appendLocations(id, listOf(loc(0)))
        val vm = viewModel(id)
        assertEquals(listOf(loc(0)), vm.state.locations)

        store.appendLocations(id, listOf(loc(20_000)))

        assertEquals(listOf(loc(0), loc(20_000)), vm.state.locations)
    }

    @Test
    fun the_drive_in_the_state_has_the_new_location_count() = runTest {
        val (id, vm) = openDrive()

        store.appendLocations(id, listOf(loc(0), loc(20_000)))

        assertEquals(2, vm.state.drive!!.locationCount)
    }

    @Test
    fun the_touched_time_gets_its_location_once_locations_arrive() = runTest {
        val (id, vm) = openDrive()
        vm.select(25_000)
        assertNull(vm.state.selectedLocation)

        store.appendLocations(id, listOf(loc(0), loc(20_000), loc(40_000)))

        assertEquals(25_000L, vm.state.selectedElapsedMs)
        assertEquals(loc(20_000), vm.state.selectedLocation)
    }

    @Test
    fun adding_locations_keeps_the_touched_time_and_the_zoom() = runTest {
        val (id, vm) = openDrive()
        vm.select(30_000)
        vm.zoom(4.0, 30_000)
        vm.pan(2_000)
        val zoomStart = vm.state.zoomStartMs
        val zoomEnd = vm.state.zoomEndMs
        assertNotNull(zoomStart)
        assertNotNull(zoomEnd)

        store.appendLocations(id, listOf(loc(0), loc(20_000)))

        assertEquals(30_000L, vm.state.selectedElapsedMs)
        assertEquals(zoomStart, vm.state.zoomStartMs)
        assertEquals(zoomEnd, vm.state.zoomEndMs)
        assertEquals(listOf(loc(0), loc(20_000)), vm.state.locations)
    }

    @Test
    fun adding_locations_keeps_the_zoom_when_nothing_is_touched() = runTest {
        val (id, vm) = openDrive()
        vm.zoom(2.0, 60_000)
        val zoomStart = vm.state.zoomStartMs
        val zoomEnd = vm.state.zoomEndMs
        assertNotNull(zoomStart)

        store.appendLocations(id, listOf(loc(0)))

        assertNull(vm.state.selectedElapsedMs)
        assertEquals(zoomStart, vm.state.zoomStartMs)
        assertEquals(zoomEnd, vm.state.zoomEndMs)
        assertEquals(listOf(loc(0)), vm.state.locations)
    }

    @Test
    fun adding_locations_keeps_the_charts() = runTest {
        val (id, vm) = openDrive()
        val charts = vm.state.charts

        store.appendLocations(id, listOf(loc(0)))

        assertEquals(charts, vm.state.charts)
        assertNull(vm.state.error)
    }
}
