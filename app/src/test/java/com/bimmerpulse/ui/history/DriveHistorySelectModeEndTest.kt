package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.DriveInfo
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DriveHistorySelectModeEndTest {

    private val store = InMemoryDriveStore()
    private lateinit var older: DriveInfo
    private lateinit var middle: DriveInfo
    private lateinit var newer: DriveInfo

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

    private fun viewModel() = DriveHistoryViewModel(store) { File("drive.csv") }

    private val DriveHistoryViewModel.state get() = uiState.value

    // ---- 1. select mode ends when the list becomes empty ----

    @Test
    fun select_mode_ends_when_every_drive_is_deleted_with_deleteSelected() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.selectAll()

        vm.deleteSelected()

        assertTrue(vm.state.drives.isEmpty())
        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun select_mode_ends_when_the_drives_are_deleted_one_by_one_with_deleteDrive() = runTest {
        val vm = viewModel()
        vm.startSelecting()

        vm.deleteDrive(older.id)
        vm.deleteDrive(middle.id)
        vm.deleteDrive(newer.id)

        assertTrue(vm.state.drives.isEmpty())
        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun select_mode_ends_when_the_store_loses_every_drive_directly() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.toggle(middle.id)

        store.delete(listOf(older.id, middle.id, newer.id))

        assertTrue(vm.state.drives.isEmpty())
        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    // ---- 2. select mode stays while drives remain ----

    @Test
    fun select_mode_stays_when_some_drives_remain_after_a_delete() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.toggle(older.id)

        vm.deleteSelected()

        assertEquals(2, vm.state.drives.size)
        assertTrue(vm.state.selecting)
    }

    @Test
    fun select_mode_stays_with_an_empty_selection_when_the_selected_drives_are_deleted() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.toggle(older.id)
        vm.toggle(newer.id)

        vm.deleteSelected()

        assertEquals(listOf(middle), vm.state.drives)
        assertTrue(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun select_mode_stays_with_an_empty_selection_when_the_selected_drive_is_deleted_with_deleteDrive() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.toggle(older.id)

        vm.deleteDrive(older.id)

        assertEquals(2, vm.state.drives.size)
        assertTrue(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun select_mode_stays_when_the_store_loses_some_drives_directly() = runTest {
        val vm = viewModel()
        vm.startSelecting()

        store.delete(listOf(older.id, middle.id))

        assertEquals(listOf(newer), vm.state.drives)
        assertTrue(vm.state.selecting)
    }

    // ---- 3. a new drive does not bring select mode back ----

    @Test
    fun a_new_drive_after_select_mode_ended_does_not_put_the_list_back_in_select_mode() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.selectAll()
        vm.deleteSelected()
        assertFalse(vm.state.selecting)

        store.seed(4_000_000)

        assertEquals(1, vm.state.drives.size)
        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    // ---- 4. select mode cannot start on an empty list ----

    @Test
    fun startSelecting_does_nothing_when_the_list_has_no_drives() = runTest {
        store.delete(listOf(older.id, middle.id, newer.id))
        val vm = viewModel()
        assertTrue(vm.state.drives.isEmpty())

        vm.startSelecting()

        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun startSelecting_does_nothing_after_every_drive_was_deleted_through_the_view_model() = runTest {
        val vm = viewModel()
        vm.selectAll()
        vm.deleteSelected()
        assertTrue(vm.state.drives.isEmpty())

        vm.startSelecting()

        assertFalse(vm.state.selecting)
    }

    // ---- 5. outside select mode an empty list changes nothing ----

    @Test
    fun an_empty_list_leaves_select_mode_off_when_it_was_not_on() = runTest {
        val vm = viewModel()
        assertFalse(vm.state.selecting)

        store.delete(listOf(older.id, middle.id, newer.id))

        assertTrue(vm.state.drives.isEmpty())
        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    @Test
    fun an_empty_list_leaves_select_mode_off_after_stopSelecting() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.stopSelecting()

        vm.deleteDrive(older.id)
        vm.deleteDrive(middle.id)
        vm.deleteDrive(newer.id)

        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }

    // ---- regression guards ----

    @Test
    fun stopSelecting_still_ends_select_mode_when_drives_are_present() = runTest {
        val vm = viewModel()
        vm.startSelecting()
        vm.toggle(middle.id)

        vm.stopSelecting()

        assertFalse(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
        assertEquals(3, vm.state.drives.size)
    }

    @Test
    fun startSelecting_still_enters_select_mode_when_drives_are_present() = runTest {
        val vm = viewModel()

        vm.startSelecting()

        assertTrue(vm.state.selecting)
        assertTrue(vm.state.selected.isEmpty())
    }
}
