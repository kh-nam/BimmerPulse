package com.bimmerpulse.data.drive

import com.bimmerpulse.data.datasource.ReadOnlyBluetoothDataSource
import com.bimmerpulse.data.probe.FakeBmwAdapter
import com.bimmerpulse.data.probe.FakeBmwAdapter.Answer
import com.bimmerpulse.data.probe.FakeBmwAdapter.Asked
import com.bimmerpulse.data.repository.VehicleRepositoryImpl
import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.ObdCommand.ENGINE_RPM
import com.bimmerpulse.domain.model.ObdCommand.VEHICLE_SPEED
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tire temperature gauges: the temperature comes from the same answer of the same DID as the pressure of that
 * tire, so one read serves both gauges.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BmwDriveReaderTireTempTest {

    private val pressures = listOf(
        BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_REAR_RIGHT
    )
    private val temps = listOf(
        BmwValue.TIRE_TEMP_FRONT_LEFT, BmwValue.TIRE_TEMP_FRONT_RIGHT, BmwValue.TIRE_TEMP_REAR_LEFT, BmwValue.TIRE_TEMP_REAR_RIGHT
    )
    private val tireDids = setOf(Asked("29", "DC98"), Asked("29", "DC99"), Asked("29", "DC9A"), Asked("29", "DC9B"))

    /** Data after "62 DC 99" (front left) of a real-looking answer: 2.600 bar (bytes 5-6) and 0x42 = 66 - 50 = 16 degrees C (byte 7). */
    private val captured = listOf(
        0x26, 0xD9, 0xC1, 0x13, 0xD3, 0x0A, 0x28, 0x42, 0x0A, 0x28, 0x11, 0x94, 0x64, 0x00, 0xFF, 0x00, 0x64,
        0x00, 0x00, 0x00, 0x00, 0x02, 0x00, 0x03, 0xFF, 0xFF
    )

    /** The real answer with another pressure (millibar) and temperature (degrees C, stored as degrees + 50). */
    private fun tireData(millibar: Int, celsius: Int) = captured.toMutableList().also {
        it[5] = millibar shr 8
        it[6] = millibar and 0xFF
        it[7] = celsius + 50
    }

    // FL 2.6 bar / 16 C, FR 2.5 bar / 18 C, RL 2.4 bar / 20 C, RR 2.3 bar / 22 C.
    private val expectedBar = mapOf(
        BmwValue.TIRE_FRONT_LEFT to 2.6, BmwValue.TIRE_FRONT_RIGHT to 2.5,
        BmwValue.TIRE_REAR_LEFT to 2.4, BmwValue.TIRE_REAR_RIGHT to 2.3
    )
    private val expectedCelsius = mapOf(
        BmwValue.TIRE_TEMP_FRONT_LEFT to 16.0, BmwValue.TIRE_TEMP_FRONT_RIGHT to 18.0,
        BmwValue.TIRE_TEMP_REAR_LEFT to 20.0, BmwValue.TIRE_TEMP_REAR_RIGHT to 22.0
    )

    private class Rig(private val scope: TestScope, var gauged: Set<BmwValue>) {
        val car = FakeBmwAdapter(scope.backgroundScope).apply {
            answersPolling = true
            replyDelayMs = 30
            speed = 0
        }
        var enabled = true
        val recorded = mutableListOf<DriveSample>()

        /** When (monotonic) each DID request reached the car, and for which DID. */
        val reads = mutableListOf<Pair<Long, Asked>>()

        private val elapsed = { scope.testScheduler.currentTime }
        val reader = BmwDriveReader(
            dids = { emptyList() },
            enabled = { enabled },
            onSample = { sample, _: BluetoothDeviceModel -> recorded.add(sample) },
            dashboardShown = { true },
            drive = { 1 },
            clock = { START + scope.testScheduler.currentTime },
            elapsedMs = elapsed,
            gauged = { gauged },
            allowed = { true }
        )
        val session = ObdSession(ReadOnlyBluetoothDataSource(car))
        private val repository = VehicleRepositoryImpl(
            session,
            commands = { listOf(ENGINE_RPM, VEHICLE_SPEED) },
            clock = { START + scope.testScheduler.currentTime },
            bmwReader = reader
        )

        init {
            car.onAsked = { reads.add(elapsed() to it) }
        }

        fun start(): Job = scope.backgroundScope.launch { repository.observeMetrics().collect { } }

        val values get() = reader.values

        fun asked(did: Asked) = car.asked.count { it == did }

        fun askedAt(did: Asked) = reads.filter { it.second == did }.map { it.first }

        val bmwCommands
            get() = car.sent.filter { it.startsWith("22") || it == "ATSH6F1" || it.startsWith("ATCEA") || it.startsWith("ATFCS") }
    }

    private fun TestScope.rig(gauged: Set<BmwValue>) = Rig(this, gauged)

    private fun Rig.answer(value: BmwValue, answer: Answer) {
        car.answers["${value.ecu} ${value.did}"] = answer
    }

    private fun Rig.answerCaptured() = answer(BmwValue.TIRE_FRONT_LEFT, Answer.Data(captured))

    private fun Rig.answerTires() {
        pressures.zip(listOf(16, 18, 20, 22)).forEach { (tire, celsius) ->
            val millibar = Math.round(expectedBar.getValue(tire) * 1000).toInt()
            answer(tire, Answer.Data(tireData(millibar, celsius)))
        }
    }

    private fun gaps(times: List<Long>) = times.zipWithNext { a, b -> b - a }

    // ---- a temperature gauge alone ----

    @Test
    fun a_temperature_gauge_alone_still_reads_the_tire_did() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_TEMP_FRONT_LEFT))
        rig.answerCaptured()
        rig.start()

        delay(60_000)

        assertTrue("${rig.car.asked}", rig.asked(Asked("29", "DC99")) >= 2)
        assertEquals(setOf(Asked("29", "DC99")), rig.car.asked.toSet())
        assertEquals(16.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_LEFT), 1e-6)
    }

    @Test
    fun a_temperature_gauge_asks_only_the_did_of_its_own_tire() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_TEMP_REAR_RIGHT))
        rig.answerTires()
        rig.start()

        delay(60_000)

        assertTrue("${rig.car.asked}", rig.car.asked.isNotEmpty())
        assertEquals(setOf(Asked("29", "DC98")), rig.car.asked.toSet())
        assertEquals(22.0, rig.values.getValue(BmwValue.TIRE_TEMP_REAR_RIGHT), 1e-6)
    }

    @Test
    fun a_temperature_gauge_is_read_while_recording_is_off() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_TEMP_FRONT_RIGHT))
        rig.enabled = false
        rig.answerTires()
        rig.start()

        delay(60_000)

        assertTrue("${rig.car.asked}", rig.asked(Asked("29", "DC9A")) >= 2)
        assertEquals(18.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_RIGHT), 1e-6)
        assertTrue("${rig.recorded}", rig.recorded.isEmpty())
    }

    @Test
    fun every_wheel_gauge_asks_the_did_of_its_own_wheel() = runTest {
        val didOf = mapOf(
            BmwValue.TIRE_FRONT_LEFT to "DC99", BmwValue.TIRE_FRONT_RIGHT to "DC9A",
            BmwValue.TIRE_REAR_LEFT to "DC9B", BmwValue.TIRE_REAR_RIGHT to "DC98",
            BmwValue.TIRE_TEMP_FRONT_LEFT to "DC99", BmwValue.TIRE_TEMP_FRONT_RIGHT to "DC9A",
            BmwValue.TIRE_TEMP_REAR_LEFT to "DC9B", BmwValue.TIRE_TEMP_REAR_RIGHT to "DC98"
        )
        didOf.forEach { (value, did) ->
            val rig = rig(setOf(value))
            // The answer of this DID: 2.55 bar (09F6) and 0x3C = 10 degrees C.
            rig.car.answers["29 $did"] = Answer.Data(captured.toMutableList().also { it[5] = 0x09; it[6] = 0xF6; it[7] = 0x3C })
            rig.start()

            delay(30_000)

            assertEquals("$value", setOf(Asked("29", did)), rig.car.asked.toSet())
            assertEquals("$value", if (value in temps) 10.0 else 2.55, rig.values.getValue(value), 1e-9)
            rig.gauged = emptySet()
            delay(5_000)
        }
    }

    // ---- pressure and temperature of the same tire ----

    @Test
    fun pressure_and_temperature_of_a_tire_come_from_one_answer() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_TEMP_FRONT_LEFT))
        rig.answerCaptured()
        rig.start()

        delay(60_000)

        assertEquals(2.6, rig.values.getValue(BmwValue.TIRE_FRONT_LEFT), 1e-9)
        assertEquals(16.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_LEFT), 1e-6)
        assertEquals(setOf(Asked("29", "DC99")), rig.car.asked.toSet())
    }

    @Test
    fun the_did_is_asked_only_once_per_turn_when_pressure_and_temperature_are_both_shown() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_TEMP_FRONT_LEFT))
        rig.answerCaptured()
        rig.start()

        delay(120_000)

        val times = rig.askedAt(Asked("29", "DC99"))
        // The pace of one tire gauge is one read every 20 s; a second read for the temperature would show up as
        // two reads close together.
        assertTrue("$times", times.size in 5..7)
        assertTrue("two reads in one turn: ${gaps(times)}", gaps(times).all { it >= 15_000 })
    }

    @Test
    fun the_temperature_gauge_does_not_add_reads_to_a_pressure_gauge() = runTest {
        val pressureOnly = rig(setOf(BmwValue.TIRE_REAR_LEFT))
        pressureOnly.answerTires()
        pressureOnly.start()
        delay(120_000)
        val withoutTemperature = pressureOnly.asked(Asked("29", "DC9B"))
        assertTrue("$withoutTemperature", withoutTemperature >= 5)

        // Same car, same time, now with the temperature gauge as well.
        val both = rig(setOf(BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_TEMP_REAR_LEFT))
        both.answerTires()
        both.start()
        delay(120_000)

        assertTrue("${both.asked(Asked("29", "DC9B"))} vs $withoutTemperature", both.asked(Asked("29", "DC9B")) <= withoutTemperature + 1)
    }

    @Test
    fun all_eight_tire_gauges_ask_each_tire_did_once_per_turn() = runTest {
        val rig = rig((pressures + temps).toSet())
        rig.answerTires()
        rig.start()

        delay(120_000)

        assertEquals(tireDids, rig.car.asked.toSet())
        tireDids.forEach { did ->
            val times = rig.askedAt(did)
            assertTrue("$did $times", times.size in 5..7)
            assertTrue("$did twice in one turn: ${gaps(times)}", gaps(times).all { it >= 15_000 })
        }
        pressures.forEach { assertEquals("$it", expectedBar.getValue(it), rig.values.getValue(it), 1e-9) }
        temps.forEach { assertEquals("$it", expectedCelsius.getValue(it), rig.values.getValue(it), 1e-6) }
    }

    @Test
    fun the_values_hold_both_the_pressure_and_the_temperature_of_an_answered_tire() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_TEMP_FRONT_RIGHT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT))
        rig.answerTires()
        rig.start()

        delay(60_000)

        assertEquals(2.5, rig.values.getValue(BmwValue.TIRE_FRONT_RIGHT), 1e-9)
        assertEquals(18.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_RIGHT), 1e-6)
        assertEquals(2.4, rig.values.getValue(BmwValue.TIRE_REAR_LEFT), 1e-9)
        // Nobody shows the temperature of the rear left tire.
        assertFalse(BmwValue.TIRE_TEMP_REAR_LEFT in rig.values.keys)
    }

    @Test
    fun a_new_answer_replaces_the_temperature() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_TEMP_FRONT_LEFT))
        rig.answerCaptured()
        rig.start()
        delay(30_000)
        assertEquals(16.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_LEFT), 1e-6)

        rig.answer(BmwValue.TIRE_FRONT_LEFT, Answer.Data(tireData(2600, 18)))
        delay(60_000)

        assertEquals(18.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_LEFT), 1e-6)
    }

    // ---- nothing shown ----

    @Test
    fun the_tire_did_is_not_asked_when_no_tire_gauge_is_shown() = runTest {
        val rig = rig(setOf(BmwValue.OIL_TEMP))
        rig.answerTires()
        rig.answer(BmwValue.OIL_TEMP, Answer.Data(listOf(0x00, 0x5A)))
        rig.start()

        delay(60_000)

        assertTrue("${rig.car.asked}", rig.car.asked.isNotEmpty())
        assertTrue("${rig.car.asked}", rig.car.asked.none { it.ecu == "29" })
        assertTrue(rig.values.keys.none { it in pressures || it in temps })
    }

    @Test
    fun nothing_is_asked_without_a_bmw_gauge() = runTest {
        val rig = rig(emptySet())
        rig.answerTires()
        rig.start()

        delay(60_000)

        assertTrue("${rig.car.asked}", rig.car.asked.isEmpty())
        assertTrue("${rig.bmwCommands}", rig.bmwCommands.isEmpty())
        assertTrue(rig.values.isEmpty())
    }

    @Test
    fun removing_the_temperature_gauge_stops_reading_the_tire() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_TEMP_FRONT_LEFT))
        rig.answerCaptured()
        rig.start()
        delay(35_000)
        assertTrue(rig.car.asked.isNotEmpty())

        rig.gauged = emptySet()
        delay(1_000) // a read under way
        val sent = rig.bmwCommands.size
        delay(2 * 60_000L)

        assertEquals(sent, rig.bmwCommands.size)
    }

    // ---- failures ----

    private suspend fun TestScope.assertNoTemperatureAfter(answer: Answer) {
        val rig = rig(setOf(BmwValue.TIRE_TEMP_FRONT_LEFT))
        rig.answer(BmwValue.TIRE_FRONT_LEFT, answer)
        rig.start()

        delay(60_000)

        assertTrue("never asked", rig.asked(Asked("29", "DC99")) >= 1)
        assertFalse("${rig.values}", BmwValue.TIRE_TEMP_FRONT_LEFT in rig.values.keys)
        assertTrue("${rig.values}", rig.values.isEmpty())
    }

    @Test
    fun no_temperature_after_no_data() = runTest { assertNoTemperatureAfter(Answer.NoData) }

    @Test
    fun no_temperature_after_a_refusal() = runTest { assertNoTemperatureAfter(Answer.Negative(0x31)) }

    @Test
    fun no_temperature_after_response_pending() = runTest { assertNoTemperatureAfter(Answer.Pending) }

    @Test
    fun no_temperature_after_a_silent_read() = runTest { assertNoTemperatureAfter(Answer.Silent) }

    @Test
    fun no_temperature_after_a_too_short_answer() = runTest { assertNoTemperatureAfter(Answer.Data(listOf(0, 0, 0, 0, 0))) }

    @Test
    fun an_answer_of_seven_bytes_gives_the_pressure_but_no_temperature() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_TEMP_FRONT_LEFT))
        rig.answer(BmwValue.TIRE_FRONT_LEFT, Answer.Data(captured.take(7)))
        rig.start()

        delay(60_000)

        assertTrue("never asked", rig.asked(Asked("29", "DC99")) >= 1)
        assertEquals(2.6, rig.values.getValue(BmwValue.TIRE_FRONT_LEFT), 1e-9)
        assertFalse("${rig.values}", BmwValue.TIRE_TEMP_FRONT_LEFT in rig.values.keys)
    }

    @Test
    fun a_failing_tire_gives_no_temperature_and_does_not_hold_back_the_others() = runTest {
        val rig = rig(temps.toSet())
        rig.answerTires()
        rig.answer(BmwValue.TIRE_FRONT_RIGHT, Answer.NoData)
        rig.start()

        delay(60_000)

        assertFalse("${rig.values}", BmwValue.TIRE_TEMP_FRONT_RIGHT in rig.values.keys)
        assertEquals(16.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_LEFT), 1e-6)
        assertEquals(20.0, rig.values.getValue(BmwValue.TIRE_TEMP_REAR_LEFT), 1e-6)
        assertEquals(22.0, rig.values.getValue(BmwValue.TIRE_TEMP_REAR_RIGHT), 1e-6)
    }

    @Test
    fun the_old_temperature_is_kept_after_a_failing_read() = runTest {
        val rig = rig(setOf(BmwValue.TIRE_TEMP_FRONT_LEFT))
        rig.answerCaptured()
        rig.start()
        delay(30_000)
        assertEquals(16.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_LEFT), 1e-6)
        val before = rig.asked(Asked("29", "DC99"))

        rig.answer(BmwValue.TIRE_FRONT_LEFT, Answer.NoData)
        delay(60_000)

        assertTrue("the failing read never happened", rig.asked(Asked("29", "DC99")) > before)
        assertEquals(16.0, rig.values.getValue(BmwValue.TIRE_TEMP_FRONT_LEFT), 1e-6)
    }

    // ---- mock adapter ----

    private fun TestScope.mockRig(gauged: Set<BmwValue>) = rig(gauged).also {
        it.car.state.value = ConnectionState.Connected("mock", "00:00:00:00:00:02", true)
    }

    @Test
    fun a_mock_adapter_gives_plausible_demo_temperatures_without_asking_the_car() = runTest {
        val rig = mockRig(temps.toSet())
        rig.answerTires()
        rig.start()

        delay(60_000)

        assertTrue("${rig.bmwCommands}", rig.bmwCommands.isEmpty())
        assertTrue("${rig.car.asked}", rig.car.asked.isEmpty())
        assertTrue("the poll did not run", rig.car.polledWith.size > 20)
        temps.forEach {
            val value = rig.values[it]
            assertTrue("$it has no demo value: ${rig.values}", value != null)
            assertTrue("$it = $value", value!! in 0.0..60.0)
        }
    }

    @Test
    fun a_mock_adapter_gives_demo_values_for_a_single_temperature_gauge() = runTest {
        val rig = mockRig(setOf(BmwValue.TIRE_TEMP_REAR_LEFT))
        rig.start()

        delay(30_000)

        val value = rig.values[BmwValue.TIRE_TEMP_REAR_LEFT]
        assertTrue("${rig.values}", value != null)
        assertTrue("$value", value!! in 0.0..60.0)
        assertTrue(rig.bmwCommands.isEmpty())
    }

    @Test
    fun a_mock_adapter_gives_demo_values_for_pressures_and_temperatures_together() = runTest {
        val rig = mockRig((pressures + temps + BmwValue.OIL_TEMP).toSet())
        rig.start()

        delay(60_000)

        assertTrue("${rig.values}", rig.values.keys.containsAll(pressures + temps + BmwValue.OIL_TEMP))
        temps.forEach { assertTrue("$it = ${rig.values[it]}", rig.values.getValue(it) in 0.0..60.0) }
        val first = rig.values.toMap()
        delay(60_000)
        assertEquals("demo values are fixed", first, rig.values.toMap())
        assertTrue(rig.bmwCommands.isEmpty())
    }

    private companion object {
        const val START = 1_800_000_000_000L
    }
}
