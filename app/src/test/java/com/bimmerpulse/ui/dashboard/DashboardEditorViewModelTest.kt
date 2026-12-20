package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeItem
import com.bimmerpulse.domain.model.GaugeStyle
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardEditorViewModelTest {

    private class FakeLayoutRepository(initial: DashboardLayout) : DashboardLayoutRepository {
        val saved = MutableStateFlow(initial)
        val saves = mutableListOf<DashboardLayout>()
        override val layout: Flow<DashboardLayout> = saved
        override suspend fun save(layout: DashboardLayout) {
            saves.add(layout)
            saved.value = layout
        }
    }

    private val start = DashboardLayout(listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.BOOST).map { GaugeItem(it) })
    private lateinit var repository: FakeLayoutRepository
    private lateinit var viewModel: DashboardEditorViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        repository = FakeLayoutRepository(start)
        viewModel = DashboardEditorViewModel(repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loads_the_saved_layout() {
        assertEquals(start, viewModel.layout.value)
    }

    @Test
    fun add_remove_and_style_changes_are_shown_and_saved_at_once() {
        viewModel.add(GaugeId.LOAD)
        viewModel.remove(GaugeId.SPEED)
        viewModel.setStyle(GaugeId.RPM, GaugeStyle.TILE)

        val expected = DashboardLayout(
            listOf(GaugeItem(GaugeId.RPM, GaugeStyle.TILE), GaugeItem(GaugeId.BOOST), GaugeItem(GaugeId.LOAD))
        )
        assertEquals(expected, viewModel.layout.value)
        assertEquals(expected, repository.saved.value)
        assertEquals(3, repository.saves.size)
    }

    @Test
    fun dragging_saves_only_the_final_order() {
        viewModel.moveWhileDragging(GaugeId.BOOST, GaugeId.SPEED)
        viewModel.moveWhileDragging(GaugeId.BOOST, GaugeId.RPM)
        assertEquals(listOf(GaugeId.BOOST, GaugeId.RPM, GaugeId.SPEED), viewModel.layout.value!!.ids)
        assertEquals(0, repository.saves.size)

        viewModel.finishDrag()

        assertEquals(listOf(repository.saved.value), repository.saves)
        assertEquals(listOf(GaugeId.BOOST, GaugeId.RPM, GaugeId.SPEED), repository.saved.value.ids)
    }

    @Test
    fun shift_is_the_one_step_reorder_and_is_saved() {
        viewModel.shift(GaugeId.RPM, 1)

        assertEquals(listOf(GaugeId.SPEED, GaugeId.RPM, GaugeId.BOOST), repository.saved.value.ids)
    }

    @Test
    fun edits_that_change_nothing_are_not_saved() {
        viewModel.add(GaugeId.RPM) // already shown
        viewModel.shift(GaugeId.RPM, -1) // already first

        assertEquals(0, repository.saves.size)
    }

    @Test
    fun reset_restores_the_default() {
        viewModel.resetToDefault()

        assertEquals(DashboardLayout.DEFAULT, viewModel.layout.value)
        assertEquals(DashboardLayout.DEFAULT, repository.saved.value)
    }
}
