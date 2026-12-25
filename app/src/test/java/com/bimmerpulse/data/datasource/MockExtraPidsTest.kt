package com.bimmerpulse.data.datasource

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorReading
import com.bimmerpulse.domain.model.SensorType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The mock adapter answers the five extra PIDs with values the parser understands. */
@OptIn(ExperimentalCoroutinesApi::class)
class MockExtraPidsTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private lateinit var mock: MockBluetoothDataSourceImpl

    @Before
    fun setUp() {
        mock = MockBluetoothDataSourceImpl(testScope)
    }

    private suspend fun TestScope.ask(pid: String): String {
        mock.connect(mock.getPairedDevices().first())
        val responses = mutableListOf<String>()
        val collector = launch(testDispatcher) { mock.incomingDataStream.collect { responses.add(it) } }
        mock.sendCommand(pid)
        advanceUntilIdle()
        collector.cancel()
        return responses.first()
    }

    private suspend fun TestScope.readings(pid: String): List<SensorReading> {
        val raw = ask(pid)
        return when (val parsed = ObdProtocolParser.parseStandard(pid, raw)) {
            is ObdParseResult.Reading -> listOf(parsed.reading)
            is ObdParseResult.Readings -> parsed.readings
            else -> error("$pid answered \"$raw\" which parsed to $parsed")
        }
    }

    private fun assertInRange(label: String, value: Double, min: Double, max: Double) =
        assertTrue("$label $value not in $min..$max", value in min..max)

    @Test
    fun the_fuel_rate_is_a_plausible_reading() = testScope.runTest {
        val reading = readings("019D").single()

        assertEquals(SensorType.FUEL_RATE, reading.type)
        assertInRange("fuel rate", reading.value, 0.0, 10.0)
    }

    @Test
    fun the_engine_friction_is_a_plausible_reading() = testScope.runTest {
        val reading = readings("018E").single()

        assertEquals(SensorType.ENGINE_FRICTION_TORQUE, reading.type)
        assertInRange("friction", reading.value, -5.0, 20.0)
    }

    @Test
    fun both_coolant_sensors_are_answered() = testScope.runTest {
        val readings = readings("0167")

        assertEquals(listOf(SensorType.COOLANT_TEMP_1, SensorType.COOLANT_TEMP_2), readings.map { it.type })
        readings.forEach { assertInRange("coolant ${it.type}", it.value, 60.0, 120.0) }
    }

    @Test
    fun both_intake_sensors_are_answered() = testScope.runTest {
        val readings = readings("0168")

        assertEquals(listOf(SensorType.INTAKE_TEMP_1, SensorType.INTAKE_TEMP_2), readings.map { it.type })
        readings.forEach { assertInRange("intake ${it.type}", it.value, -20.0, 80.0) }
    }

    @Test
    fun the_downstream_catalyst_is_a_plausible_reading() = testScope.runTest {
        val reading = readings("013E").single()

        assertEquals(SensorType.CATALYST_TEMP_DOWNSTREAM, reading.type)
        assertInRange("catalyst", reading.value, 0.0, 900.0)
    }

    @Test
    fun the_answers_are_positive_responses_not_errors() = testScope.runTest {
        listOf("019D", "018E", "0167", "0168", "013E").forEach { pid ->
            val raw = ask(pid)
            assertTrue("$pid -> $raw", raw.uppercase().replace(" ", "").startsWith("41${pid.substring(2)}"))
        }
    }
}
