package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.DriveSample
import com.bimmerpulse.data.drive.DriveStore
import com.bimmerpulse.data.drive.InMemoryDriveStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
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
class DriveHistoryViewModelTest {

    private val store = InMemoryDriveStore()
    private lateinit var older: DriveInfo
    private lateinit var middle: DriveInfo
    private lateinit var newer: DriveInfo

    private val exported = mutableListOf<List<DriveInfo>>()
    private var export: suspend (List<DriveInfo>) -> File = { File("drive.csv") }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        older = store.seed(1_000_000)
        middle = store.seed(2_000_000)
        newer = store.seed(3_000_000)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = DriveHistoryViewModel(store) { exported.add(it); export(it) }

    private val DriveHistoryViewModel.state get() = uiState.value

    @Test
    fun drives_are_listed_newest_first_and_follow_the_store() = runTest {
        val vm = viewModel()
        assertEquals(listOf(newer, middle, older), vm.state.drives)

        val latest = store.seed(4_000_000)

        assertEquals(listOf(latest, newer, middle, older), vm.state.drives)
    }

    @Test
    fun a_database_that_cannot_be_read_gives_an_empty_list_and_an_error() = runTest {
        val broken = object : DriveStore by store {
            override val drives: Flow<List<DriveInfo>> = flow { throw IOException("cannot open the database") }
        }

        val vm = DriveHistoryViewModel(broken) { File("drive.csv") }

        assertTrue(vm.state.drives.isEmpty())
        assertNotNull(vm.state.error)

        vm.selectAll()
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun drives_are_selected_one_by_one_or_all_at_once() = runTest {
        val vm = viewModel()

        vm.toggle(older.id)
        vm.toggle(newer.id)
        assertEquals(setOf(older.id, newer.id), vm.state.selected)

        vm.toggle(older.id)
        assertEquals(setOf(newer.id), vm.state.selected)

        vm.selectAll()
        assertEquals(setOf(older.id, middle.id, newer.id), vm.state.selected)

        vm.clearSelection()
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun only_drives_in_the_list_can_be_selected() = runTest {
        val vm = viewModel()
        vm.toggle(999)
        vm.selectAll()
        assertFalse(999L in vm.state.selected)

        store.delete(listOf(middle.id)) // gone from elsewhere

        assertEquals(setOf(older.id, newer.id), vm.state.selected)
    }

    @Test
    fun delete_removes_the_selected_drives_only() = runTest {
        val vm = viewModel()
        vm.toggle(older.id)
        vm.toggle(newer.id)

        vm.deleteSelected()

        assertEquals(listOf(middle), store.all)
        assertEquals(listOf(middle), vm.state.drives)
        assertTrue(vm.state.selected.isEmpty())
        assertNull(vm.state.error)
    }

    @Test
    fun a_failed_delete_is_reported() = runTest {
        val vm = viewModel()
        vm.toggle(older.id)
        store.failDelete = true

        vm.deleteSelected()

        assertNotNull(vm.state.error)
        assertEquals(3, vm.state.drives.size)
    }

    @Test
    fun export_takes_the_selected_drives_in_list_order_and_offers_the_file_once() = runTest {
        val vm = viewModel()
        vm.toggle(older.id)
        vm.toggle(newer.id)

        vm.exportSelected()

        assertEquals(listOf(listOf(newer, older)), exported)
        assertEquals(File("drive.csv"), vm.state.exportedFile)
        assertFalse(vm.state.exporting)
        assertNull(vm.state.error)

        vm.onShared()
        assertNull(vm.state.exportedFile)
    }

    @Test
    fun a_second_export_while_one_runs_is_ignored() = runTest {
        val finished = CompletableDeferred<File>()
        export = { finished.await() }
        val vm = viewModel()
        vm.toggle(older.id)

        vm.exportSelected()
        assertTrue(vm.state.exporting)
        vm.exportSelected()
        assertEquals(1, exported.size)

        finished.complete(File("drive.csv"))
        assertFalse(vm.state.exporting)
        assertEquals(File("drive.csv"), vm.state.exportedFile)
    }

    @Test
    fun export_without_a_selection_does_nothing() = runTest {
        val vm = viewModel()

        vm.exportSelected()

        assertTrue(exported.isEmpty())
        assertFalse(vm.state.exporting)
        assertNull(vm.state.exportedFile)
    }

    @Test
    fun a_failed_export_is_reported_and_can_be_tried_again() = runTest {
        export = { throw IOException("no space left") }
        val vm = viewModel()
        vm.toggle(older.id)

        vm.exportSelected()

        assertNotNull(vm.state.error)
        assertFalse(vm.state.exporting)
        assertNull(vm.state.exportedFile)

        export = { File("drive.csv") }
        vm.exportSelected()
        assertEquals(File("drive.csv"), vm.state.exportedFile)
    }

    // ---- distance ----

    /** An odometer value as stored: [tenthsKm] in four bytes, big-endian. */
    private fun odometer(timeMs: Long, tenthsKm: Long) =
        DriveSample(timeMs, "01A6", listOf(24, 16, 8, 0).map { ((tenthsKm shr it) and 0xFF).toInt() })

    private fun rpm(timeMs: Long) = DriveSample(timeMs, "010C", listOf(0x1A, 0xF8))

    private val DriveHistoryViewModel.distances get() = state.distancesKm

    private fun DriveHistoryViewModel.assertDistance(km: Double, drive: Long) {
        val actual = distances[drive]
        assertNotNull("no distance for drive $drive in $distances", actual)
        assertEquals(km, actual!!, 0.001)
    }

    @Test
    fun each_drive_shows_the_last_odometer_value_minus_the_first() = runTest {
        val long = store.seed(
            4_000_000,
            listOf(
                rpm(4_000_000), odometer(4_000_100, 232_898), rpm(4_001_000), odometer(4_100_000, 233_200),
                odometer(4_200_000, 233_510), rpm(4_200_100)
            )
        )
        val short = store.seed(5_000_000, listOf(odometer(5_000_000, 233_510), odometer(5_100_000, 233_522)))

        val vm = viewModel()

        vm.assertDistance(61.2, long.id)
        vm.assertDistance(1.2, short.id)
        assertEquals(setOf(long.id, short.id), vm.distances.keys) // the others have no odometer value
    }

    @Test
    fun a_drive_with_fewer_than_two_odometer_values_has_no_distance() = runTest {
        val none = store.seed(4_000_000, listOf(rpm(4_000_000), rpm(4_001_000)))
        val one = store.seed(5_000_000, listOf(rpm(5_000_000), odometer(5_000_100, 233_510), rpm(5_001_000)))
        val standing = store.seed(6_000_000, listOf(odometer(6_000_000, 233_510), odometer(6_100_000, 233_510)))

        val vm = viewModel()

        vm.assertDistance(0.0, standing.id) // two values: a distance, even if it is zero
        assertFalse(none.id in vm.distances)
        assertFalse(one.id in vm.distances)
    }

    @Test
    fun the_distance_of_a_drive_being_recorded_follows_its_new_values() = runTest {
        val vm = viewModel()
        val id = store.createDrive(4_000_000, "OBDLink", false)
        store.append(id, listOf(rpm(4_000_000), odometer(4_000_100, 233_500)))
        assertFalse(id in vm.distances)

        store.append(id, listOf(odometer(4_100_000, 233_505)))
        vm.assertDistance(0.5, id)

        store.append(id, listOf(rpm(4_150_000)))
        vm.assertDistance(0.5, id)

        store.append(id, listOf(odometer(4_200_000, 233_512)))
        vm.assertDistance(1.2, id)
    }

    @Test
    fun a_deleted_drive_loses_its_distance() = runTest {
        val gone = store.seed(4_000_000, listOf(odometer(4_000_000, 100), odometer(4_100_000, 110)))
        val kept = store.seed(5_000_000, listOf(odometer(5_000_000, 110), odometer(5_100_000, 130)))
        val vm = viewModel()
        vm.toggle(gone.id)

        vm.deleteSelected()

        assertEquals(setOf(kept.id), vm.distances.keys)
        vm.assertDistance(2.0, kept.id)
    }

    @Test
    fun a_drive_whose_values_cannot_be_read_has_no_distance_and_the_list_still_works() = runTest {
        val bad = store.seed(4_000_000, listOf(odometer(4_000_000, 100), odometer(4_100_000, 110)))
        val good = store.seed(5_000_000, listOf(odometer(5_000_000, 110), odometer(5_100_000, 130)))
        val partly = object : DriveStore by store {
            override suspend fun samples(driveId: Long): List<DriveSample> =
                if (driveId == bad.id) throw IOException("damaged row") else store.samples(driveId)

            override suspend fun samples(driveId: Long, signal: String): List<DriveSample> =
                samples(driveId).filter { it.signal == signal }
        }

        val vm = DriveHistoryViewModel(partly) { File("drive.csv") }

        assertEquals(listOf(good, bad, newer, middle, older), vm.state.drives)
        vm.assertDistance(2.0, good.id)
        assertFalse(bad.id in vm.distances)

        // Still following the store.
        val latest = store.seed(6_000_000, listOf(odometer(6_000_000, 130), odometer(6_100_000, 133)))
        assertEquals(latest, vm.state.drives.first())
        vm.assertDistance(0.3, latest.id)
        vm.selectAll()
        assertTrue(bad.id in vm.state.selected)
    }
}
