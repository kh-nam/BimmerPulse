package com.bimmerpulse.ui.history

import com.bimmerpulse.data.drive.LocationAccess
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteHintTest {

    // ---- requirement 7: a drive without positions and something the user can change ----

    @Test
    fun no_positions_with_the_permission_off_points_to_the_route_recording_setting() {
        val hint = routeHint(hasLocations = false, access = LocationAccess.OFF, locationServiceOn = true)
        assertNotNull(hint)
        assertTrue(hint, hint!!.contains("Route recording", ignoreCase = true))
    }

    @Test
    fun no_positions_with_the_permission_while_in_use_points_to_the_route_recording_setting() {
        val hint = routeHint(hasLocations = false, access = LocationAccess.WHILE_IN_USE, locationServiceOn = true)
        assertNotNull(hint)
        assertTrue(hint, hint!!.contains("Route recording", ignoreCase = true))
    }

    @Test
    fun no_positions_with_the_permission_not_always_and_the_location_service_off_points_to_the_setting() {
        listOf(LocationAccess.OFF, LocationAccess.WHILE_IN_USE).forEach { access ->
            val hint = routeHint(hasLocations = false, access = access, locationServiceOn = false)
            assertNotNull(access.name, hint)
            assertTrue("$access: $hint", hint!!.contains("Route recording", ignoreCase = true))
        }
    }

    @Test
    fun no_positions_with_always_and_the_location_service_off_says_to_turn_the_location_on() {
        val hint = routeHint(hasLocations = false, access = LocationAccess.ALWAYS, locationServiceOn = false)
        assertNotNull(hint)
        assertTrue(hint, hint!!.contains("location", ignoreCase = true))
    }

    @Test
    fun the_hint_for_the_location_service_differs_from_the_hint_for_the_permission() {
        val service = routeHint(hasLocations = false, access = LocationAccess.ALWAYS, locationServiceOn = false)
        val permission = routeHint(hasLocations = false, access = LocationAccess.OFF, locationServiceOn = true)
        assertNotNull(service)
        assertNotNull(permission)
        assertTrue("service: $service, permission: $permission", service != permission)
    }

    // ---- requirement 8: nothing stops positions now ----

    @Test
    fun no_positions_with_always_and_the_location_service_on_gets_no_hint() {
        assertNull(routeHint(hasLocations = false, access = LocationAccess.ALWAYS, locationServiceOn = true))
    }

    // ---- requirement 9: a drive with positions ----

    @Test
    fun a_drive_with_positions_never_gets_a_hint() {
        LocationAccess.entries.forEach { access ->
            listOf(true, false).forEach { serviceOn ->
                assertNull("$access, service on = $serviceOn",
                    routeHint(hasLocations = true, access = access, locationServiceOn = serviceOn))
            }
        }
    }
}
