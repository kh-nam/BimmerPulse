package com.bimmerpulse.data.probe

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.probe.FakeBmwAdapter.Asked
import com.bimmerpulse.data.session.ObdSession
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleSpeedTest {

    private val adapter = FakeBmwAdapter()

    /** The read-only source throws on any command that is not allowed, so nothing writing can slip in. */
    private val session = ObdSession(ReadOnlyBluetoothDataSource(adapter))

    private suspend fun send(vararg commands: String) = commands.forEach { session.query(it, 1_000) }

    private suspend fun checkWithReply(reply: String?): VehicleMotion {
        adapter.overrides["010D"] = reply
        return VehicleSpeed(session).check()
    }

    private suspend fun assertMotion(expected: VehicleMotion, vararg replies: String?) {
        for (reply in replies) {
            assertEquals("reply ${reply?.replace("\r", "\\r")}", expected, checkWithReply(reply))
        }
    }

    @Test
    fun speed_zero_means_stopped() = runTest {
        assertMotion(VehicleMotion.STOPPED, "41 0D 00", "410D00")
    }

    @Test
    fun any_other_speed_means_moving() = runTest {
        assertMotion(VehicleMotion.MOVING, "41 0D 01", "41 0D 32", "41 0D FF", "410D05")
    }

    @Test
    fun several_ecus_that_all_report_zero_mean_stopped() = runTest {
        assertMotion(VehicleMotion.STOPPED, "41 0D 00\r41 0D 00\r41 0D 00")
    }

    @Test
    fun one_ecu_reporting_a_speed_is_enough_for_moving() = runTest {
        assertMotion(VehicleMotion.MOVING, "41 0D 00\r41 0D 05", "41 0D 05\r41 0D 00", "41 0D 00\r41 0D 00\r41 0D 01")
    }

    @Test
    fun a_protocol_search_line_before_the_answer_is_ignored() = runTest {
        assertMotion(VehicleMotion.STOPPED, "SEARCHING...\r41 0D 00")
        assertMotion(VehicleMotion.MOVING, "SEARCHING...\r41 0D 10")
    }

    @Test
    fun an_answer_without_a_speed_is_unknown() = runTest {
        assertMotion(
            VehicleMotion.UNKNOWN,
            "NO DATA", "?", "UNABLE TO CONNECT", "CAN ERROR", "STOPPED", "",
            "7F 01 12", "41 0C 1A F8", "41 0D", "41 0D ZZ"
        )
    }

    @Test
    fun no_answer_at_all_is_unknown() = runTest {
        assertMotion(VehicleMotion.UNKNOWN, null)
    }

    @Test
    fun only_the_speed_request_and_adapter_settings_are_sent() = runTest {
        VehicleSpeed(session).check()

        assertTrue("${adapter.sent}", "010D" in adapter.sent)
        assertTrue("${adapter.sent}", adapter.sent.all { it == "010D" || it.startsWith("AT") })
        assertTrue("${adapter.sent}", "ATZ" !in adapter.sent)
    }

    @Test
    fun the_speed_is_read_from_the_car() = runTest {
        adapter.speed = 80

        assertEquals(VehicleMotion.MOVING, VehicleSpeed(session).check())
    }

    @Test
    fun it_asks_with_standard_addressing_and_restores_the_bmw_addressing_afterwards() = runTest {
        val setup = listOf("ATH1", "ATSH6F1", "ATCEA18", "ATCRA618")
        send(*setup.toTypedArray())

        val motion = VehicleSpeed(session) { setup }.check()

        assertEquals(VehicleMotion.STOPPED, motion)
        assertTrue("${adapter.sent}", adapter.speedAskedPlain.isNotEmpty() && adapter.speedAskedPlain.all { it })
        send("22DA25")
        assertEquals(listOf(Asked("18", "DA25")), adapter.asked)
    }

    @Test
    fun a_physical_engine_address_is_restored_whatever_the_result_is() = runTest {
        val setup = listOf("ATSH7E0", "ATCRA7E8")
        send(*setup.toTypedArray())
        val speed = VehicleSpeed(session) { setup }

        for ((kmh, expected) in listOf(0 to VehicleMotion.STOPPED, 20 to VehicleMotion.MOVING, null to VehicleMotion.UNKNOWN)) {
            adapter.clearHistory()
            adapter.speed = kmh

            assertEquals(expected, speed.check())
            send("22F186")

            assertTrue("$kmh ${adapter.sent}", adapter.speedAskedPlain.isNotEmpty() && adapter.speedAskedPlain.all { it })
            assertEquals("$kmh ${adapter.sent}", listOf(Asked("7E0", "F186")), adapter.asked)
        }
    }

    @Test
    fun the_setup_to_restore_is_read_anew_for_every_check() = runTest {
        var setup = listOf("ATSH7E0", "ATCRA7E8")
        send(*setup.toTypedArray())
        val speed = VehicleSpeed(session) { setup }
        speed.check()

        setup = emptyList()
        adapter.clearHistory()
        speed.check()
        send("22F186")

        assertEquals("${adapter.sent}", listOf(Asked(null, "F186")), adapter.asked)
    }
}
