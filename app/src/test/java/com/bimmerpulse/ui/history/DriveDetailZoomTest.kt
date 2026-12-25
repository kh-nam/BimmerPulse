package com.bimmerpulse.ui.history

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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.abs

@OptIn(ExperimentalCoroutinesApi::class)
class DriveDetailZoomTest {

    private val store = InMemoryDriveStore()
    private val startMs = 5_000_000L
    private val tol = 5L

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

    /** Samples at the start, the middle and the end of a drive of [durationMs]. */
    private fun samplesOf(durationMs: Long) =
        listOf(rpm(0, 800), rpm(durationMs / 2, 2000), rpm(durationMs, 1500))

    private fun viewModel(driveId: Long) =
        DriveDetailViewModel(store, driveId, { File("drive.csv") }, UnconfinedTestDispatcher())

    /** A view model over a loaded drive of [durationMs]. */
    private fun loaded(durationMs: Long = 100_000): DriveDetailViewModel {
        val vm = viewModel(store.seed(startMs, samplesOf(durationMs)).id)
        assertEquals(durationMs, vm.state.charts!!.durationMs)
        return vm
    }

    /** A view model that has no charts, because the samples cannot be read. */
    private fun withoutCharts(): DriveDetailViewModel {
        val drive = store.seed(startMs, samplesOf(100_000))
        store.failing = true
        val vm = viewModel(drive.id)
        assertNull(vm.state.charts)
        return vm
    }

    private val DriveDetailViewModel.state get() = uiState.value

    private val DriveDetailUiState.length get() = visibleEndMs - visibleStartMs

    private fun assertNear(expected: Long, actual: Long, message: String = "") {
        assertTrue("$message expected $expected but was $actual", abs(expected - actual) <= tol)
    }

    private fun assertWithinDrive(state: DriveDetailUiState) {
        val duration = state.charts!!.durationMs
        assertTrue("start ${state.visibleStartMs}", state.visibleStartMs >= 0)
        assertTrue("end ${state.visibleEndMs}", state.visibleEndMs <= duration)
        assertTrue("start ${state.visibleStartMs} end ${state.visibleEndMs}", state.visibleStartMs < state.visibleEndMs)
    }

    private fun assertWholeDrive(vm: DriveDetailViewModel) {
        assertFalse(vm.state.zoomed)
        assertNull(vm.state.zoomStartMs)
        assertNull(vm.state.zoomEndMs)
        assertEquals(0L, vm.state.visibleStartMs)
        assertEquals(vm.state.charts!!.durationMs, vm.state.visibleEndMs)
    }

    // ---- 1. initial state ----

    @Test
    fun without_zoom_the_whole_drive_is_shown() = runTest {
        val vm = loaded(100_000)

        assertFalse(vm.state.zoomed)
        assertEquals(0L, vm.state.visibleStartMs)
        assertEquals(100_000L, vm.state.visibleEndMs)
        assertNull(vm.state.zoomStartMs)
        assertNull(vm.state.zoomEndMs)
    }

    @Test
    fun before_charts_exist_nothing_is_zoomed_and_the_range_is_empty() = runTest {
        val vm = withoutCharts()

        assertFalse(vm.state.zoomed)
        assertEquals(0L, vm.state.visibleStartMs)
        assertEquals(0L, vm.state.visibleEndMs)
    }

    // ---- 2. zooming in ----

    @Test
    fun zooming_in_shrinks_the_shown_length_by_the_factor_and_marks_it_zoomed() = runTest {
        val vm = loaded(100_000)

        vm.zoom(2.0, 50_000)

        assertTrue(vm.state.zoomed)
        assertNotNull(vm.state.zoomStartMs)
        assertNotNull(vm.state.zoomEndMs)
        assertNear(50_000, vm.state.length)
        assertWithinDrive(vm.state)
    }

    @Test
    fun zooming_in_keeps_the_focus_at_the_same_relative_position() = runTest {
        val vm = loaded(100_000)

        vm.zoom(4.0, 25_000)

        // Not zoomed before, so the focus was at 25 % of the range.
        assertNear(25_000, vm.state.length)
        assertNear(vm.state.visibleStartMs + vm.state.length / 4, 25_000)
        assertWithinDrive(vm.state)
    }

    @Test
    fun zooming_in_again_keeps_the_focus_at_its_relative_position_inside_the_shown_range() = runTest {
        val vm = loaded(100_000)
        vm.zoom(2.0, 50_000)
        val focus = vm.state.visibleStartMs + vm.state.length * 3 / 4
        val lengthBefore = vm.state.length

        vm.zoom(2.0, focus)

        assertNear(lengthBefore / 2, vm.state.length)
        assertNear(vm.state.visibleStartMs + vm.state.length * 3 / 4, focus)
        assertWithinDrive(vm.state)
    }

    @Test
    fun zooming_in_a_lot_stops_at_the_minimum_length() = runTest {
        val vm = loaded(100_000)

        vm.zoom(1_000.0, 50_000)

        assertTrue(vm.state.zoomed)
        assertNear(MIN_VISIBLE_MS, vm.state.length)
        assertTrue(vm.state.length >= MIN_VISIBLE_MS)
        assertWithinDrive(vm.state)
    }

    @Test
    fun zooming_in_step_by_step_never_goes_below_the_minimum_length() = runTest {
        val vm = loaded(100_000)

        repeat(20) {
            vm.zoom(2.0, 40_000)
            assertTrue(vm.state.length >= MIN_VISIBLE_MS)
            assertWithinDrive(vm.state)
        }

        assertNear(MIN_VISIBLE_MS, vm.state.length)
        assertTrue(vm.state.zoomed)
    }

    @Test
    fun zooming_in_at_the_edges_keeps_the_range_inside_the_drive() = runTest {
        val vm = loaded(100_000)

        vm.zoom(4.0, 0)
        assertWithinDrive(vm.state)
        assertNear(25_000, vm.state.length)
        assertEquals(0L, vm.state.visibleStartMs)

        vm.resetZoom()
        vm.zoom(4.0, 100_000)
        assertWithinDrive(vm.state)
        assertNear(25_000, vm.state.length)
        assertEquals(100_000L, vm.state.visibleEndMs)
    }

    @Test
    fun a_focus_outside_the_drive_still_gives_a_range_inside_the_drive() = runTest {
        val vm = loaded(100_000)

        vm.zoom(4.0, -50_000)
        assertWithinDrive(vm.state)
        assertTrue(vm.state.zoomed)

        vm.resetZoom()
        vm.zoom(4.0, 900_000)
        assertWithinDrive(vm.state)
        assertTrue(vm.state.zoomed)
    }

    // ---- 3. zooming out ----

    @Test
    fun zooming_out_enlarges_the_shown_range() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)
        val lengthBefore = vm.state.length

        vm.zoom(0.5, vm.state.visibleStartMs + lengthBefore / 2)

        assertNear(lengthBefore * 2, vm.state.length)
        assertTrue(vm.state.zoomed)
        assertWithinDrive(vm.state)
    }

    @Test
    fun zooming_out_to_the_whole_drive_is_no_longer_zoomed() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)

        vm.zoom(0.1, 50_000)

        assertWholeDrive(vm)
    }

    @Test
    fun zooming_out_when_not_zoomed_keeps_the_whole_drive() = runTest {
        val vm = loaded(100_000)

        vm.zoom(0.5, 50_000)

        assertWholeDrive(vm)
    }

    // ---- 4. short drives ----

    @Test
    fun a_drive_of_the_minimum_length_cannot_be_zoomed_in() = runTest {
        val vm = loaded(MIN_VISIBLE_MS)

        vm.zoom(2.0, MIN_VISIBLE_MS / 2)

        assertWholeDrive(vm)
    }

    @Test
    fun a_drive_shorter_than_the_minimum_length_cannot_be_zoomed_in() = runTest {
        val vm = loaded(4_000)

        vm.zoom(3.0, 2_000)

        assertWholeDrive(vm)
    }

    // ---- 5. invalid input and no charts ----

    @Test
    fun an_invalid_factor_is_ignored_when_not_zoomed() = runTest {
        val vm = loaded(100_000)

        listOf(0.0, -1.0, -0.5, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach {
            vm.zoom(it, 50_000)
            assertWholeDrive(vm)
        }
    }

    @Test
    fun an_invalid_factor_is_ignored_when_zoomed() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)
        val start = vm.state.zoomStartMs
        val end = vm.state.zoomEndMs

        listOf(0.0, -1.0, -0.5, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach {
            vm.zoom(it, 50_000)
            assertTrue(vm.state.zoomed)
            assertEquals(start, vm.state.zoomStartMs)
            assertEquals(end, vm.state.zoomEndMs)
        }
    }

    @Test
    fun zoom_pan_and_showRange_without_charts_do_nothing() = runTest {
        val vm = withoutCharts()

        vm.zoom(2.0, 50_000)
        vm.pan(1_000)
        vm.showRange(10_000, 50_000)
        vm.resetZoom()

        assertFalse(vm.state.zoomed)
        assertNull(vm.state.zoomStartMs)
        assertNull(vm.state.zoomEndMs)
        assertEquals(0L, vm.state.visibleStartMs)
        assertEquals(0L, vm.state.visibleEndMs)
        assertNull(vm.state.charts)
    }

    // ---- 6. pan ----

    @Test
    fun pan_moves_the_shown_range_later_and_earlier_keeping_its_length() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)
        val start = vm.state.visibleStartMs
        val length = vm.state.length

        vm.pan(1_000)
        assertNear(start + 1_000, vm.state.visibleStartMs)
        assertNear(length, vm.state.length)
        assertTrue(vm.state.zoomed)

        vm.pan(-3_000)
        assertNear(start - 2_000, vm.state.visibleStartMs)
        assertNear(length, vm.state.length)
        assertWithinDrive(vm.state)
    }

    @Test
    fun a_big_pan_later_ends_at_the_end_of_the_drive_with_the_same_length() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)
        val length = vm.state.length

        vm.pan(10_000_000)

        assertEquals(100_000L, vm.state.visibleEndMs)
        assertNear(length, vm.state.length)
        assertTrue(vm.state.zoomed)
    }

    @Test
    fun a_big_pan_earlier_ends_at_the_start_of_the_drive_with_the_same_length() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)
        val length = vm.state.length

        vm.pan(-10_000_000)

        assertEquals(0L, vm.state.visibleStartMs)
        assertNear(length, vm.state.length)
        assertTrue(vm.state.zoomed)
    }

    @Test
    fun the_biggest_possible_pans_are_clamped_too() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)
        val length = vm.state.length

        vm.pan(Long.MAX_VALUE)
        assertEquals(100_000L, vm.state.visibleEndMs)
        assertNear(length, vm.state.length)

        vm.pan(Long.MIN_VALUE)
        assertEquals(0L, vm.state.visibleStartMs)
        assertNear(length, vm.state.length)
    }

    @Test
    fun pan_does_nothing_when_not_zoomed() = runTest {
        val vm = loaded(100_000)

        vm.pan(5_000)
        assertWholeDrive(vm)

        vm.pan(-5_000)
        assertWholeDrive(vm)
    }

    // ---- 7. reset ----

    @Test
    fun resetZoom_shows_the_whole_drive_again() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)
        assertTrue(vm.state.zoomed)

        vm.resetZoom()

        assertWholeDrive(vm)
    }

    @Test
    fun resetZoom_when_not_zoomed_changes_nothing() = runTest {
        val vm = loaded(100_000)

        vm.resetZoom()

        assertWholeDrive(vm)
    }

    // ---- 8. selection ----

    @Test
    fun zoom_pan_showRange_and_resetZoom_do_not_change_the_selection() = runTest {
        val vm = loaded(100_000)
        vm.select(90_000)

        vm.zoom(4.0, 10_000)
        assertTrue(vm.state.visibleEndMs < 90_000)
        assertEquals(90_000L, vm.state.selectedElapsedMs)

        vm.pan(5_000)
        assertEquals(90_000L, vm.state.selectedElapsedMs)

        vm.showRange(0, 30_000)
        assertEquals(90_000L, vm.state.selectedElapsedMs)

        vm.zoom(0.5, 15_000)
        assertEquals(90_000L, vm.state.selectedElapsedMs)

        vm.resetZoom()
        assertEquals(90_000L, vm.state.selectedElapsedMs)
    }

    @Test
    fun without_a_selection_zooming_does_not_create_one() = runTest {
        val vm = loaded(100_000)

        vm.zoom(4.0, 10_000)
        vm.pan(1_000)
        vm.showRange(0, 30_000)
        vm.resetZoom()

        assertNull(vm.state.selectedElapsedMs)
    }

    @Test
    fun select_works_while_zoomed_for_any_time_in_the_drive() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)

        vm.select(0)
        assertEquals(0L, vm.state.selectedElapsedMs)

        vm.select(100_000)
        assertEquals(100_000L, vm.state.selectedElapsedMs)

        vm.select(50_001)
        assertEquals(50_001L, vm.state.selectedElapsedMs)

        vm.clearSelection()
        assertNull(vm.state.selectedElapsedMs)
        assertTrue(vm.state.zoomed)
    }

    // ---- 9. a drive that grows ----

    @Test
    fun a_zoomed_range_stays_exactly_as_it_was_when_the_drive_grows() = runTest {
        val id = store.createDrive(startMs, "OBDLink", false)
        store.append(id, samplesOf(100_000))
        val vm = viewModel(id)
        vm.zoom(4.0, 50_000)
        val start = vm.state.zoomStartMs
        val end = vm.state.zoomEndMs
        val visibleStart = vm.state.visibleStartMs
        val visibleEnd = vm.state.visibleEndMs

        store.append(id, listOf(rpm(120_000, 1200), rpm(150_000, 1300)))

        assertEquals(150_000L, vm.state.charts!!.durationMs)
        assertTrue(vm.state.zoomed)
        assertEquals(start, vm.state.zoomStartMs)
        assertEquals(end, vm.state.zoomEndMs)
        assertEquals(visibleStart, vm.state.visibleStartMs)
        assertEquals(visibleEnd, vm.state.visibleEndMs)
    }

    @Test
    fun the_whole_drive_follows_the_new_end_when_it_grows_without_zoom() = runTest {
        val id = store.createDrive(startMs, "OBDLink", false)
        store.append(id, samplesOf(100_000))
        val vm = viewModel(id)
        assertEquals(100_000L, vm.state.visibleEndMs)

        store.append(id, listOf(rpm(150_000, 1300)))

        assertEquals(150_000L, vm.state.charts!!.durationMs)
        assertFalse(vm.state.zoomed)
        assertEquals(0L, vm.state.visibleStartMs)
        assertEquals(150_000L, vm.state.visibleEndMs)
    }

    // ---- 10. showRange ----

    @Test
    fun showRange_shows_that_range() = runTest {
        val vm = loaded(100_000)

        vm.showRange(20_000, 60_000)

        assertTrue(vm.state.zoomed)
        assertNear(20_000, vm.state.visibleStartMs)
        assertNear(60_000, vm.state.visibleEndMs)
        assertNotNull(vm.state.zoomStartMs)
        assertNotNull(vm.state.zoomEndMs)
    }

    @Test
    fun showRange_clamps_the_range_into_the_drive() = runTest {
        val vm = loaded(100_000)

        vm.showRange(-5_000, 30_000)
        assertTrue(vm.state.zoomed)
        assertEquals(0L, vm.state.visibleStartMs)
        assertNear(30_000, vm.state.visibleEndMs)

        vm.showRange(70_000, 500_000)
        assertTrue(vm.state.zoomed)
        assertNear(70_000, vm.state.visibleStartMs)
        assertEquals(100_000L, vm.state.visibleEndMs)
    }

    @Test
    fun showRange_of_the_whole_drive_is_not_zoomed() = runTest {
        val vm = loaded(100_000)
        vm.zoom(4.0, 50_000)

        vm.showRange(0, 100_000)
        assertWholeDrive(vm)

        vm.zoom(4.0, 50_000)
        vm.showRange(-1_000, 200_000)
        assertWholeDrive(vm)
    }

    @Test
    fun showRange_of_a_too_short_range_is_made_at_least_the_minimum_length() = runTest {
        val vm = loaded(100_000)

        vm.showRange(40_000, 41_000)

        assertTrue(vm.state.zoomed)
        assertTrue(vm.state.length >= MIN_VISIBLE_MS - tol)
        assertWithinDrive(vm.state)
    }

    @Test
    fun showRange_with_equal_or_reversed_bounds_gives_at_least_the_minimum_length() = runTest {
        val vm = loaded(100_000)

        vm.showRange(50_000, 50_000)
        assertTrue(vm.state.zoomed)
        assertTrue(vm.state.length >= MIN_VISIBLE_MS - tol)
        assertWithinDrive(vm.state)

        vm.showRange(60_000, 40_000)
        assertTrue(vm.state.zoomed)
        assertTrue(vm.state.length >= MIN_VISIBLE_MS - tol)
        assertWithinDrive(vm.state)
    }

    @Test
    fun showRange_with_equal_bounds_at_the_edges_stays_inside_the_drive() = runTest {
        val vm = loaded(100_000)

        vm.showRange(0, 0)
        assertTrue(vm.state.length >= MIN_VISIBLE_MS - tol)
        assertWithinDrive(vm.state)

        vm.showRange(100_000, 100_000)
        assertTrue(vm.state.length >= MIN_VISIBLE_MS - tol)
        assertWithinDrive(vm.state)
    }

    @Test
    fun showRange_on_a_short_drive_shows_the_whole_drive() = runTest {
        val vm = loaded(5_000)

        vm.showRange(1_000, 2_000)

        assertWholeDrive(vm)
    }

    @Test
    fun showRange_does_not_change_the_selection_and_select_still_works() = runTest {
        val vm = loaded(100_000)
        vm.select(80_000)

        vm.showRange(10_000, 30_000)
        assertEquals(80_000L, vm.state.selectedElapsedMs)

        vm.select(20_000)
        assertEquals(20_000L, vm.state.selectedElapsedMs)
    }
}
