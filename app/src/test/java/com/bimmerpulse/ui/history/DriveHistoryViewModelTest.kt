package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.DriveInfo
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
}
