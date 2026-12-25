package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.DriveSample
import com.bimmerpulse.data.drive.InMemoryDriveStore
import com.bimmerpulse.data.drive.buildDriveCharts
import kotlinx.coroutines.CompletableDeferred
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
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DriveDetailViewModelTest {

    private val store = InMemoryDriveStore()
    private val startMs = 5_000_000L

    private val exported = mutableListOf<List<DriveInfo>>()
    private var export: suspend (List<DriveInfo>) -> File = { File("drive.csv") }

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

    private fun speed(offsetMs: Long, kmh: Int) = DriveSample(startMs + offsetMs, "010D", listOf(kmh))

    /** Samples over 10 s. */
    private val tenSeconds = listOf(rpm(0, 800), speed(100, 0), rpm(5_000, 2000), speed(5_100, 50), rpm(10_000, 1500))

    private fun viewModel(driveId: Long) =
        DriveDetailViewModel(store, driveId, { exported.add(it); export(it) }, UnconfinedTestDispatcher())

    private val DriveDetailViewModel.state get() = uiState.value

    // ---- loading ----

    @Test
    fun a_drive_with_samples_loads_with_charts_built_from_them() = runTest {
        val drive = store.seed(startMs, tenSeconds)

        val vm = viewModel(drive.id)

        assertEquals(drive, vm.state.drive)
        assertFalse(vm.state.loading)
        assertEquals(buildDriveCharts(tenSeconds), vm.state.charts)
        assertNull(vm.state.error)
        assertNull(vm.state.selectedElapsedMs)
        assertFalse(vm.state.deleted)
    }

    @Test
    fun a_drive_without_samples_loads_with_an_empty_chart_list() = runTest {
        val drive = store.seed(startMs, emptyList())

        val vm = viewModel(drive.id)

        assertFalse(vm.state.loading)
        assertNotNull(vm.state.charts)
        assertTrue(vm.state.charts!!.charts.isEmpty())
        assertNull(vm.state.error)
    }

    @Test
    fun samples_that_cannot_be_read_give_an_error_and_no_charts() = runTest {
        val drive = store.seed(startMs, tenSeconds)
        store.failing = true

        val vm = viewModel(drive.id)

        assertFalse(vm.state.loading)
        assertNull(vm.state.charts)
        assertNotNull(vm.state.error)
    }

    // ---- selection ----

    @Test
    fun select_sets_the_touched_time_and_clearSelection_removes_it() = runTest {
        val vm = viewModel(store.seed(startMs, tenSeconds).id)

        vm.select(4_000)
        assertEquals(4_000L, vm.state.selectedElapsedMs)

        vm.select(0)
        assertEquals(0L, vm.state.selectedElapsedMs)

        vm.select(10_000)
        assertEquals(10_000L, vm.state.selectedElapsedMs)

        vm.clearSelection()
        assertNull(vm.state.selectedElapsedMs)
    }

    @Test
    fun a_selected_time_outside_the_drive_is_clamped_into_it() = runTest {
        val vm = viewModel(store.seed(startMs, tenSeconds).id)
        val duration = vm.state.charts!!.durationMs
        assertEquals(10_000L, duration)

        vm.select(-500)
        assertEquals(0L, vm.state.selectedElapsedMs)

        vm.select(duration + 7_000)
        assertEquals(duration, vm.state.selectedElapsedMs)

        vm.select(Long.MAX_VALUE)
        assertEquals(duration, vm.state.selectedElapsedMs)
    }

    @Test
    fun select_does_nothing_while_there_are_no_charts() = runTest {
        val drive = store.seed(startMs, tenSeconds)
        store.failing = true
        val vm = viewModel(drive.id)
        assertNull(vm.state.charts)

        vm.select(3_000)

        assertNull(vm.state.selectedElapsedMs)
    }

    // ---- a drive that is still being recorded ----

    @Test
    fun charts_are_rebuilt_when_samples_are_added_and_the_selection_is_kept() = runTest {
        val id = store.createDrive(startMs, "OBDLink", false)
        val first = listOf(rpm(0, 800), rpm(1_000, 900))
        store.append(id, first)
        val vm = viewModel(id)
        assertEquals(buildDriveCharts(first), vm.state.charts)
        vm.select(500)

        val more = listOf(rpm(2_000, 1000), rpm(6_000, 1200))
        store.append(id, more)

        assertEquals(buildDriveCharts(first + more), vm.state.charts)
        assertEquals(6_000L, vm.state.charts!!.durationMs)
        assertEquals(500L, vm.state.selectedElapsedMs)
        assertEquals(first.size + more.size, vm.state.drive!!.sampleCount)
        assertFalse(vm.state.loading)
        assertNull(vm.state.error)
    }

    @Test
    fun a_selection_at_the_end_stays_selected_when_the_drive_grows() = runTest {
        val id = store.createDrive(startMs, "OBDLink", false)
        store.append(id, listOf(rpm(0, 800), rpm(1_000, 900)))
        val vm = viewModel(id)
        vm.select(1_000)

        store.append(id, listOf(rpm(3_000, 1000)))

        assertEquals(1_000L, vm.state.selectedElapsedMs)
        assertEquals(3_000L, vm.state.charts!!.durationMs)
    }

    // ---- export ----

    @Test
    fun export_gives_exactly_this_drive_to_the_export_and_offers_the_file_once() = runTest {
        val other = store.seed(startMs - 100_000, tenSeconds)
        val drive = store.seed(startMs, tenSeconds)
        val vm = viewModel(drive.id)

        vm.exportDrive()

        assertEquals(listOf(listOf(drive)), exported)
        assertTrue(other !in exported.single())
        assertEquals(File("drive.csv"), vm.state.exportedFile)
        assertFalse(vm.state.exporting)
        assertNull(vm.state.error)

        vm.onShared()
        assertNull(vm.state.exportedFile)
    }

    @Test
    fun exporting_is_true_while_it_runs_and_a_second_call_does_nothing() = runTest {
        val finished = CompletableDeferred<File>()
        export = { finished.await() }
        val vm = viewModel(store.seed(startMs, tenSeconds).id)

        vm.exportDrive()
        assertTrue(vm.state.exporting)
        assertNull(vm.state.exportedFile)

        vm.exportDrive()
        assertEquals(1, exported.size)

        finished.complete(File("done.csv"))
        assertFalse(vm.state.exporting)
        assertEquals(File("done.csv"), vm.state.exportedFile)
        assertEquals(1, exported.size)
    }

    @Test
    fun a_failed_export_is_reported_and_can_be_tried_again() = runTest {
        export = { throw IOException("no space left") }
        val vm = viewModel(store.seed(startMs, tenSeconds).id)

        vm.exportDrive()

        assertNotNull(vm.state.error)
        assertFalse(vm.state.exporting)
        assertNull(vm.state.exportedFile)

        export = { File("drive.csv") }
        vm.exportDrive()
        assertEquals(File("drive.csv"), vm.state.exportedFile)
        assertFalse(vm.state.exporting)
    }

    // ---- delete ----

    @Test
    fun delete_removes_this_drive_only_and_marks_the_screen_as_done() = runTest {
        val other = store.seed(startMs - 100_000, tenSeconds)
        val drive = store.seed(startMs, tenSeconds)
        val vm = viewModel(drive.id)

        vm.deleteDrive()

        assertEquals(listOf(other), store.all)
        assertTrue(vm.state.deleted)
        assertNull(vm.state.error)
    }

    @Test
    fun a_failed_delete_is_reported_and_the_drive_stays() = runTest {
        val drive = store.seed(startMs, tenSeconds)
        val vm = viewModel(drive.id)
        store.failDelete = true

        vm.deleteDrive()

        assertNotNull(vm.state.error)
        assertFalse(vm.state.deleted)
        assertEquals(listOf(drive), store.all)
    }

    @Test
    fun a_drive_deleted_elsewhere_marks_the_screen_as_done() = runTest {
        store.seed(startMs - 100_000, tenSeconds)
        val drive = store.seed(startMs, tenSeconds)
        val vm = viewModel(drive.id)
        assertFalse(vm.state.deleted)

        store.delete(listOf(drive.id))

        assertTrue(vm.state.deleted)
    }

    @Test
    fun other_drives_being_deleted_does_not_close_the_screen() = runTest {
        val other = store.seed(startMs - 100_000, tenSeconds)
        val drive = store.seed(startMs, tenSeconds)
        val vm = viewModel(drive.id)

        store.delete(listOf(other.id))

        assertFalse(vm.state.deleted)
        assertEquals(drive, vm.state.drive)
    }
}
