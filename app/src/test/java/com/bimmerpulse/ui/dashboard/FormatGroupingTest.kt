package com.bimmerpulse.ui.dashboard

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** `Double?.format(decimals, grouping)`: the text of a gauge value. */
class FormatGroupingTest {

    private val savedLocale = Locale.getDefault()

    @After
    fun restoreLocale() {
        Locale.setDefault(savedLocale)
    }

    @Test
    fun grouping_adds_a_comma_after_the_thousands() {
        assertEquals("23,456.7", 23456.7.format(1, grouping = true))
        assertEquals("1,234", 1234.0.format(0, grouping = true))
        assertEquals("1,234,567.9", 1234567.89.format(1, grouping = true))
        assertEquals("1,000.0", 1000.0.format(1, true))
    }

    @Test
    fun grouping_leaves_numbers_below_a_thousand_alone() {
        assertEquals("999.0", 999.0.format(1, grouping = true))
        assertEquals("0.0", 0.0.format(1, grouping = true))
        assertEquals("12", 12.0.format(0, grouping = true))
    }

    @Test
    fun grouping_works_for_negative_numbers() {
        assertEquals("-1,234.5", (-1234.5).format(1, grouping = true))
    }

    @Test
    fun without_grouping_there_is_no_separator_as_before() {
        assertEquals("23456.7", 23456.7.format(1))
        assertEquals("23456.7", 23456.7.format(1, grouping = false))
        assertEquals("1234", 1234.0.format(0))
        assertEquals("2.6", 2.6.format(1))
        assertEquals("2.60", 2.6.format(2))
        assertEquals("19", 18.8888.format(0))
    }

    @Test
    fun a_missing_value_is_two_dashes_with_or_without_grouping() {
        val none: Double? = null

        assertEquals("--", none.format(1))
        assertEquals("--", none.format(0, grouping = true))
        assertEquals("--", none.format(1, grouping = false))
    }

    @Test
    fun the_text_is_the_same_whatever_the_phone_language_is() {
        Locale.setDefault(Locale.GERMANY)
        assertEquals("23,456.7", 23456.7.format(1, grouping = true))
        assertEquals("2.6", 2.6.format(1))

        Locale.setDefault(Locale.FRANCE)
        assertEquals("23,456.7", 23456.7.format(1, grouping = true))
        assertEquals("2.6", 2.6.format(1))
    }
}
