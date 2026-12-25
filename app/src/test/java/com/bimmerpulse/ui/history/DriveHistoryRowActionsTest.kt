package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.DriveInfo
import com.bimmerpulse.data.drive.InMemoryDriveStore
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
class DriveHistoryRowActionsTest {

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

    // ---- select mode ----

    @Test
    fun the_list_does_not_start_in_select_mode() = runTest {
        assertFalse(viewModel().state.selecting)
    }

    @Test
    fun startSelecting_enters_select_mode_with_nothing_selected() = runTest {
        val vm = viewModel()

        vm.startSelecting()

        assertTrue(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun startSelecting_clears_what_was_selected_before() = runTest {
        val vm = viewModel()
        vm.toggle(older.id)

        vm.startSelecting()

        assertTrue(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun drives_can_be_selected_in_select_mode() = runTest {
        val vm = viewModel()
        vm.startSelecting()

        vm.toggle(middle.id)

        assertTrue(vm.state.selecting)
        assertEquals(setOf(middle.id), vm.state.selected)
    }

    @Test
    fun stopSelecting_leaves_select_mode_and_clears_the_selection() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.toggle(older.id)
        vm.toggle(newer.id)
        assertEquals(2, vm.state.selected.size)

        vm.stopSelecting()

        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun stopSelecting_clears_a_selection_that_was_made_with_toggle_only() = runTest {
        val vm = viewModel()
        vm.toggle(middle.id)

        vm.stopSelecting()

        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun the_drives_stay_in_the_list_when_select_mode_changes() = runTest {
        val vm = viewModel()

        vm.startSelecting()
        vm.stopSelecting()

        assertEquals(listOf(newer, middle, older), vm.state.drives)
    }

    // ---- export one drive ----

    @Test
    fun exportDrive_exports_exactly_that_drive_and_offers_the_file() = runTest {
        val vm = viewModel()

        vm.exportDrive(middle.id)

        assertEquals(listOf(listOf(middle)), exported)
        assertEquals(File("drive.csv"), vm.state.exportedFile)
        assertFalse(vm.state.exporting)
        assertNull(vm.state.error)

        vm.onShared()
        assertNull(vm.state.exportedFile)
    }

    @Test
    fun exportDrive_ignores_the_current_selection() = runTest {
        val vm = viewModel()
        vm.toggle(older.id)
        vm.toggle(newer.id)

        vm.exportDrive(middle.id)

        assertEquals(listOf(listOf(middle)), exported)
    }

    @Test
    fun exportDrive_of_an_unknown_id_does_nothing() = runTest {
        val vm = viewModel()

        vm.exportDrive(999)

        assertTrue(exported.isEmpty())
        assertNull(vm.state.exportedFile)
        assertFalse(vm.state.exporting)
        assertNull(vm.state.error)
    }

    @Test
    fun exportDrive_does_nothing_while_an_export_runs() = runTest {
        val finished = CompletableDeferred<File>()
        export = { finished.await() }
        val vm = viewModel()

        vm.exportDrive(older.id)
        assertTrue(vm.state.exporting)
        vm.exportDrive(newer.id)
        assertEquals(listOf(listOf(older)), exported)

        finished.complete(File("done.csv"))
        assertFalse(vm.state.exporting)
        assertEquals(File("done.csv"), vm.state.exportedFile)
        assertEquals(1, exported.size)
    }

    @Test
    fun exportDrive_does_nothing_while_a_selection_export_runs() = runTest {
        val finished = CompletableDeferred<File>()
        export = { finished.await() }
        val vm = viewModel()
        vm.toggle(older.id)
        vm.exportSelected()
        assertTrue(vm.state.exporting)

        vm.exportDrive(newer.id)

        assertEquals(1, exported.size)
        finished.complete(File("done.csv"))
        assertFalse(vm.state.exporting)
    }

    @Test
    fun a_failed_exportDrive_is_reported_and_can_be_tried_again() = runTest {
        export = { throw IOException("no space left") }
        val vm = viewModel()

        vm.exportDrive(older.id)

        assertNotNull(vm.state.error)
        assertFalse(vm.state.exporting)
        assertNull(vm.state.exportedFile)

        export = { File("drive.csv") }
        vm.exportDrive(older.id)
        assertEquals(File("drive.csv"), vm.state.exportedFile)
    }

    // ---- delete one drive ----

    @Test
    fun deleteDrive_removes_only_that_drive() = runTest {
        val vm = viewModel()

        vm.deleteDrive(middle.id)

        assertEquals(listOf(newer, older), store.all)
        assertEquals(listOf(newer, older), vm.state.drives)
        assertNull(vm.state.error)
    }

    @Test
    fun deleteDrive_keeps_the_selection_of_other_drives() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.toggle(older.id)
        vm.toggle(newer.id)

        vm.deleteDrive(middle.id)

        assertEquals(setOf(older.id, newer.id), vm.state.selected)
        assertTrue(vm.state.selecting)
    }

    @Test
    fun deleteDrive_takes_the_drive_out_of_the_selection() = runTest {
        val vm = viewModel()
        vm.toggle(older.id)
        vm.toggle(newer.id)

        vm.deleteDrive(older.id)

        assertEquals(listOf(newer, middle), store.all)
        assertEquals(setOf(newer.id), vm.state.selected)
        assertFalse(older.id in vm.state.selected)
    }

    @Test
    fun deleteDrive_of_an_unknown_id_does_nothing() = runTest {
        val vm = viewModel()
        vm.toggle(older.id)

        vm.deleteDrive(999)

        assertEquals(listOf(newer, middle, older), store.all)
        assertEquals(listOf(newer, middle, older), vm.state.drives)
        assertEquals(setOf(older.id), vm.state.selected)
        assertNull(vm.state.error)
    }

    @Test
    fun a_failed_deleteDrive_is_reported_and_nothing_is_removed() = runTest {
        val vm = viewModel()
        vm.toggle(older.id)
        store.failDelete = true

        vm.deleteDrive(older.id)

        assertNotNull(vm.state.error)
        assertEquals(3, vm.state.drives.size)
        assertEquals(3, store.all.size)
    }
}
