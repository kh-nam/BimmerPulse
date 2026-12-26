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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.cos

@OptIn(ExperimentalCoroutinesApi::class)
class DriveDetailHeadingTest {

    private val store = InMemoryDriveStore()
    private val startMs = 5_000_000L
    private val metersPerDegree = 111_195.0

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

    private fun samples(durationMs: Long = 200_000) =
        listOf(rpm(0, 800), rpm(durationMs / 2, 2000), rpm(durationMs, 1500))

    /** A position [northM] metres north and [eastM] metres east of a base point, at [offsetMs] into the drive. */
    private fun loc(offsetMs: Long, northM: Double, eastM: Double) = DriveLocation(
        startMs + offsetMs,
        37.0 + northM / metersPerDegree,
        127.0 + eastM / (metersPerDegree * cos(Math.toRadians(37.0))),
    )

    private fun viewModel(driveId: Long) =
        DriveDetailViewModel(store, driveId, { File("drive.csv") }, UnconfinedTestDispatcher())

    private fun loaded(locations: List<DriveLocation>): DriveDetailViewModel {
        val drive = store.seed(startMs, samples())
        store.seedLocations(drive.id, locations)
        return viewModel(drive.id)
    }

    private val DriveDetailViewModel.state get() = uiState.value

    private fun angleDiff(a: Double, b: Double): Double {
        val d = abs(a - b) % 360.0
        return if (d > 180.0) 360.0 - d else d
    }

    private fun assertHeading(expected: Double, actual: Float?) {
        assertNotNull("heading should not be null", actual)
        assertTrue(
            "expected heading about $expected but was $actual",
            angleDiff(expected, actual!!.toDouble()) <= 2.0,
        )
    }

    // North for the first 20 s, then east.
    private val track = listOf(
        loc(0, 0.0, 0.0),
        loc(10_000, 100.0, 0.0),
        loc(20_000, 200.0, 0.0),
        loc(30_000, 200.0, 100.0),
        loc(40_000, 200.0, 200.0),
    )

    @Test
    fun nothing_touched_gives_no_heading() = runTest {
        val vm = loaded(track)

        assertNull(vm.state.selectedElapsedMs)
        assertNull(vm.state.selectedHeading)
    }

    @Test
    fun touching_a_time_gives_the_heading_at_that_time() = runTest {
        val vm = loaded(track)

        vm.select(10_000)
        assertHeading(0.0, vm.state.selectedHeading)

        vm.select(40_000)
        assertHeading(90.0, vm.state.selectedHeading)
    }

    @Test
    fun a_time_between_positions_uses_the_latest_position_before_it() = runTest {
        val vm = loaded(track)

        vm.select(25_000)

        // Selected position is at 20 s, arrived heading north.
        assertHeading(0.0, vm.state.selectedHeading)
    }

    @Test
    fun touching_the_start_uses_the_direction_to_the_next_position() = runTest {
        val vm = loaded(track)

        vm.select(0)

        assertHeading(0.0, vm.state.selectedHeading)
    }

    @Test
    fun touching_before_the_first_location_gives_no_heading() = runTest {
        val vm = loaded(listOf(loc(10_000, 0.0, 0.0), loc(20_000, 0.0, 100.0)))

        vm.select(5_000)

        assertNull(vm.state.selectedLocation)
        assertNull(vm.state.selectedHeading)
    }

    @Test
    fun touching_too_long_after_the_last_location_gives_no_heading() = runTest {
        val vm = loaded(listOf(loc(0, 0.0, 0.0), loc(10_000, 0.0, 100.0)))

        vm.select(10_000 + MAX_LOCATION_GAP_MS)
        assertNotNull(vm.state.selectedHeading)

        vm.select(10_000 + MAX_LOCATION_GAP_MS + 1)
        assertNull(vm.state.selectedLocation)
        assertNull(vm.state.selectedHeading)
    }

    @Test
    fun a_drive_without_locations_has_no_heading() = runTest {
        val vm = loaded(emptyList())

        vm.select(20_000)

        assertNull(vm.state.selectedHeading)
    }

    @Test
    fun a_car_parked_the_whole_drive_has_no_heading() = runTest {
        val parked = listOf(
            loc(0, 0.0, 0.0),
            loc(10_000, 0.5, 0.0),
            loc(20_000, 0.0, 0.5),
            loc(30_000, 0.0, 0.0),
        )
        val vm = loaded(parked)

        vm.select(20_000)

        assertNotNull(vm.state.selectedLocation)
        assertNull(vm.state.selectedHeading)
    }

    @Test
    fun a_stopped_car_keeps_the_direction_it_arrived_from() = runTest {
        val stopped = listOf(
            loc(0, 0.0, 0.0),
            loc(10_000, 0.0, 100.0),
            loc(20_000, 0.0, 100.0),
            loc(30_000, 0.0, 100.0),
        )
        val vm = loaded(stopped)

        vm.select(30_000)

        assertHeading(90.0, vm.state.selectedHeading)
    }

    @Test
    fun a_stopped_car_whose_fixes_drift_keeps_the_direction_it_arrived_from() = runTest {
        // Arrived heading east, stopped at (0, 600); the GPS fixes then drift 6 and 8 m.
        val drifting = listOf(
            loc(0, 0.0, 0.0),
            loc(10_000, 0.0, 300.0),
            loc(20_000, 0.0, 600.0),
            loc(30_000, 6.0, 600.0), // 6 m north
            loc(40_000, 0.0, 592.0), // 8 m west
        )
        val vm = loaded(drifting)

        vm.select(30_000)
        assertHeading(90.0, vm.state.selectedHeading)

        vm.select(40_000)
        assertHeading(90.0, vm.state.selectedHeading)
    }

    @Test
    fun a_position_isolated_by_gaps_has_no_heading() = runTest {
        val isolated = listOf(
            loc(0, 0.0, 0.0),
            loc(60_000, 0.0, 500.0),
            loc(120_000, 0.0, 1_000.0),
        )
        val vm = loaded(isolated)

        vm.select(60_000)

        assertNotNull(vm.state.selectedLocation)
        assertNull(vm.state.selectedHeading)
    }

    @Test
    fun clearing_the_selection_clears_the_heading() = runTest {
        val vm = loaded(track)
        vm.select(40_000)
        assertNotNull(vm.state.selectedHeading)

        vm.clearSelection()

        assertNull(vm.state.selectedHeading)
    }

    @Test
    fun the_heading_changes_when_another_time_is_touched() = runTest {
        val vm = loaded(track)

        vm.select(20_000)
        assertHeading(0.0, vm.state.selectedHeading)

        vm.select(30_000)
        assertHeading(90.0, vm.state.selectedHeading)
    }

    @Test
    fun zooming_and_panning_do_not_change_the_heading() = runTest {
        val vm = loaded(track)
        vm.select(40_000)
        assertHeading(90.0, vm.state.selectedHeading)

        vm.zoom(4.0, 10_000)
        assertHeading(90.0, vm.state.selectedHeading)
        vm.pan(5_000)
        assertHeading(90.0, vm.state.selectedHeading)
        vm.resetZoom()
        assertHeading(90.0, vm.state.selectedHeading)
    }

    @Test
    fun charts_load_but_there_is_no_heading_when_loading_locations_fails() = runTest {
        val drive = store.seed(startMs, samples())
        store.seedLocations(drive.id, track)
        store.failLocations = true

        val vm = viewModel(drive.id)
        vm.select(20_000)

        assertNotNull(vm.state.charts)
        assertNull(vm.state.selectedHeading)
    }
}
