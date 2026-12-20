package com.bimmerpulse.ui.dashboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** Content widths are the screen width minus the grid's 2 x 12 dp padding. */
class DashboardGridTest {

    @Test
    fun phones_in_portrait_keep_six_columns() {
        assertEquals(6, dashboardColumns(336f)) // 360 dp phone
        assertEquals(6, dashboardColumns(388f)) // 412 dp phone
    }

    @Test
    fun phones_in_landscape_get_twice_the_columns_so_gauges_keep_their_size() {
        assertEquals(12, dashboardColumns(776f)) // 800 dp
        assertEquals(12, dashboardColumns(867f)) // 891 dp
    }

    @Test
    fun tablets_get_more_columns() {
        assertEquals(18, dashboardColumns(1256f)) // 1280 dp
    }

    @Test
    fun columns_always_fit_both_gauge_spans() {
        listOf(0f, 100f, 336f, 599f, 600f, 867f, 1256f, 2000f).forEach {
            val columns = dashboardColumns(it)
            assertEquals(0, columns % 3)
            assertEquals(0, columns % 2)
        }
    }
}
