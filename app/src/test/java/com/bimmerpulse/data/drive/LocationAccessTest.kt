package com.bimmerpulse.data.drive

import org.junit.Assert.assertEquals
import org.junit.Test

class LocationAccessTest {

    @Test
    fun without_fine_and_without_background_it_is_off() {
        assertEquals(LocationAccess.OFF, locationAccessOf(fine = false, background = false))
    }

    @Test
    fun without_fine_it_is_off_even_when_background_is_granted() {
        assertEquals(LocationAccess.OFF, locationAccessOf(fine = false, background = true))
    }

    @Test
    fun with_fine_but_without_background_it_is_while_in_use() {
        assertEquals(LocationAccess.WHILE_IN_USE, locationAccessOf(fine = true, background = false))
    }

    @Test
    fun with_fine_and_background_it_is_always() {
        assertEquals(LocationAccess.ALWAYS, locationAccessOf(fine = true, background = true))
    }
}
