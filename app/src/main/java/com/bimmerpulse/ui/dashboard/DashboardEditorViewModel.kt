package com.bimmerpulse.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bimmerpulse.domain.model.DashboardLayout
import com.bimmerpulse.domain.model.GaugeId
import com.bimmerpulse.domain.model.GaugeStyle
import com.bimmerpulse.domain.repository.DashboardLayoutRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Edits the dashboard layout. Every change is saved right away (the dashboard and its polling follow it), except
 * while dragging: [moveWhileDragging] only updates the screen and [finishDrag] saves the final order, so a drag
 * does not write the settings file on every row it passes.
 */
class DashboardEditorViewModel(private val repository: DashboardLayoutRepository) : ViewModel() {

    private val _layout = MutableStateFlow<DashboardLayout?>(null)

    /** Null until the saved layout is loaded. */
    val layout: StateFlow<DashboardLayout?> = _layout.asStateFlow()

    init {
        // Only this editor writes the layout, so after this first read the local copy stays the truth.
        viewModelScope.launch { _layout.value = repository.layout.first() }
    }

    fun add(id: GaugeId) = editAndSave { it.add(id) }

    fun remove(id: GaugeId) = editAndSave { it.remove(id) }

    fun setStyle(id: GaugeId, style: GaugeStyle) = editAndSave { it.withStyle(id, style) }

    /** One step up (-1) or down (+1); the non-drag way to reorder (accessibility actions). */
    fun shift(id: GaugeId, delta: Int) = editAndSave { it.shift(id, delta) }

    fun resetToDefault() = editAndSave { DashboardLayout.DEFAULT }

    fun moveWhileDragging(id: GaugeId, target: GaugeId) {
        _layout.value = _layout.value?.move(id, target)
    }

    fun finishDrag() {
        _layout.value?.let(::save)
    }

    private fun editAndSave(edit: (DashboardLayout) -> DashboardLayout) {
        val current = _layout.value ?: return // not loaded yet: nothing on screen to edit
        val edited = edit(current)
        if (edited == current) return
        _layout.value = edited
        save(edited)
    }

    private fun save(layout: DashboardLayout) {
        viewModelScope.launch { repository.save(layout) }
    }
}
