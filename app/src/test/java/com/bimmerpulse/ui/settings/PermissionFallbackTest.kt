package com.bimmerpulse.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionFallbackTest {

    // ---- requirement 1: refused at once, the system showed no page ----

    @Test
    fun a_refusal_right_away_opens_the_app_info() {
        assertTrue(shouldOpenAppInfo(granted = false, waitedMs = 0))
    }

    @Test
    fun a_refusal_just_under_the_limit_opens_the_app_info() {
        assertTrue(shouldOpenAppInfo(granted = false, waitedMs = NO_PAGE_SHOWN_MS - 1))
    }

    @Test
    fun a_quick_refusal_opens_the_app_info() {
        assertTrue(shouldOpenAppInfo(granted = false, waitedMs = 120))
    }

    // ---- requirement 2: refused after the user saw the page ----

    @Test
    fun a_refusal_exactly_at_the_limit_opens_nothing() {
        assertFalse(shouldOpenAppInfo(granted = false, waitedMs = NO_PAGE_SHOWN_MS))
    }

    @Test
    fun a_refusal_after_the_limit_opens_nothing() {
        assertFalse(shouldOpenAppInfo(granted = false, waitedMs = NO_PAGE_SHOWN_MS + 1))
    }

    @Test
    fun a_refusal_after_a_long_time_opens_nothing() {
        assertFalse(shouldOpenAppInfo(granted = false, waitedMs = 8_000))
    }

    // ---- requirement 3: granted ----

    @Test
    fun a_grant_right_away_opens_nothing() {
        assertFalse(shouldOpenAppInfo(granted = true, waitedMs = 0))
    }

    @Test
    fun a_grant_under_the_limit_opens_nothing() {
        assertFalse(shouldOpenAppInfo(granted = true, waitedMs = NO_PAGE_SHOWN_MS - 1))
    }

    @Test
    fun a_grant_after_the_limit_opens_nothing() {
        assertFalse(shouldOpenAppInfo(granted = true, waitedMs = 5_000))
    }
}
