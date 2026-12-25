package com.bimmerpulse.data.parser

import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorReading
import com.bimmerpulse.domain.model.SensorType

/**
 * Pure Kotlin (no Android dependency) converter from raw ELM327 text to domain values.
 * Assumes headers are off (ATH0); echo/linefeed noise and spacing are tolerated.
 */
object ObdProtocolParser {

    private val ADAPTER_ERRORS = setOf(
        "?", "UNABLETOCONNECT", "CANERROR", "BUSINIT:ERROR", "BUSERROR", "BUFFERFULL",
        "STOPPED", "ERROR", "FBERROR", "DATAERROR", "LVRESET"
    )

    /**
     * Parses a Mode 01 response for [command] (e.g. "010C" with "41 0C 1A F8\r\n>").
     * Supported PIDs: 05 coolant, 0C RPM, 0D speed, 42 control module (battery) voltage, and the extended
     * 04 engine load, 0B intake manifold pressure, 33 barometric pressure, 23 fuel rail pressure,
     * 62 actual torque (%), 63 reference torque (Nm), 0F intake air temp, 46 ambient temp, 11 throttle,
     * 49 accelerator pedal D, 0E timing advance, 2F fuel level, 3C catalyst temp B1S1, 06/07 short/long term
     * fuel trim B1, 44 commanded lambda, 43 absolute load, 1F run time, A6 odometer, 9D engine fuel rate (g/s),
     * 8E engine friction torque (%), 3E catalyst temp B1S2, and the two-sensor PIDs 67 (coolant) and 68 (intake
     * air), which give [ObdParseResult.Readings].
     */
    fun parseStandard(command: String, rawResponse: String): ObdParseResult {
        val cmd = clean(command)
        if (!Regex("^01[0-9A-F]{2}$").matches(cmd)) return ObdParseResult.Malformed("Not a Mode 01 command: $command")
        val pid = cmd.substring(2)

        val lines = joinMultiFrame(responseLines(rawResponse))
        classifyNonData(lines)?.let { return it }

        val data = payloadAfter(lines, "41$pid")
            ?: return ObdParseResult.Malformed("No 41$pid response in: ${lines.joinToString(" | ")}")
        val bytes = hexToBytes(data) ?: return ObdParseResult.Malformed("Invalid hex: $data")

        fun reading(type: SensorType, minBytes: Int, calc: (List<Int>) -> Double): ObdParseResult =
            if (bytes.size < minBytes) ObdParseResult.Malformed("PID $pid needs $minBytes data bytes, got ${bytes.size}")
            else ObdParseResult.Reading(SensorReading(type, calc(bytes)))

        /** Two-sensor PID: a presence byte (bit 0 = sensor 1, bit 1 = sensor 2), then one byte per sensor, - 40 °C. */
        fun sensors(first: SensorType, second: SensorType): ObdParseResult {
            if (bytes.isEmpty()) return ObdParseResult.Malformed("PID $pid needs a presence byte")
            val readings = listOf(first, second).withIndex().filter { (i, _) -> bytes[0] shr i and 1 == 1 }.map { (i, type) ->
                val value = bytes.getOrNull(1 + i)
                    ?: return ObdParseResult.Malformed("PID $pid has no byte for sensor ${i + 1}")
                SensorReading(type, value - 40.0)
            }
            return if (readings.isEmpty()) ObdParseResult.Malformed("PID $pid reports no sensor")
            else ObdParseResult.Readings(readings)
        }

        return when (pid) {
            "0C" -> reading(SensorType.RPM, 2) { (it[0] * 256 + it[1]) / 4.0 }
            "0D" -> reading(SensorType.SPEED, 1) { it[0].toDouble() }
            "05" -> reading(SensorType.COOLANT_TEMP, 1) { it[0] - 40.0 }
            "42" -> reading(SensorType.BATTERY_VOLTAGE, 2) { (it[0] * 256 + it[1]) / 1000.0 }
            "04" -> reading(SensorType.ENGINE_LOAD, 1) { it[0] * 100.0 / 255.0 }
            "0B" -> reading(SensorType.MANIFOLD_PRESSURE, 1) { it[0].toDouble() }
            "33" -> reading(SensorType.BAROMETRIC_PRESSURE, 1) { it[0].toDouble() }
            "23" -> reading(SensorType.FUEL_RAIL_PRESSURE, 2) { (it[0] * 256 + it[1]) * 10.0 }
            "62" -> reading(SensorType.ACTUAL_TORQUE, 1) { it[0] - 125.0 }
            "63" -> reading(SensorType.REFERENCE_TORQUE, 2) { (it[0] * 256 + it[1]).toDouble() }
            "0F" -> reading(SensorType.INTAKE_AIR_TEMP, 1) { it[0] - 40.0 }
            "46" -> reading(SensorType.AMBIENT_AIR_TEMP, 1) { it[0] - 40.0 }
            "11" -> reading(SensorType.THROTTLE_POSITION, 1) { it[0] * 100.0 / 255.0 }
            "49" -> reading(SensorType.ACCELERATOR_PEDAL, 1) { it[0] * 100.0 / 255.0 }
            "0E" -> reading(SensorType.TIMING_ADVANCE, 1) { it[0] / 2.0 - 64.0 }
            "2F" -> reading(SensorType.FUEL_LEVEL, 1) { it[0] * 100.0 / 255.0 }
            "3C" -> reading(SensorType.CATALYST_TEMP, 2) { (it[0] * 256 + it[1]) / 10.0 - 40.0 }
            "06" -> reading(SensorType.SHORT_TERM_FUEL_TRIM, 1) { (it[0] - 128) * 100.0 / 128.0 }
            "07" -> reading(SensorType.LONG_TERM_FUEL_TRIM, 1) { (it[0] - 128) * 100.0 / 128.0 }
            "44" -> reading(SensorType.COMMANDED_LAMBDA, 2) { (it[0] * 256 + it[1]) * 2.0 / 65_536.0 }
            "43" -> reading(SensorType.ABSOLUTE_LOAD, 2) { (it[0] * 256 + it[1]) * 100.0 / 255.0 }
            "1F" -> reading(SensorType.RUN_TIME, 2) { (it[0] * 256 + it[1]).toDouble() }
            "A6" -> reading(SensorType.ODOMETER, 4) { bytes -> bytes.take(4).fold(0L) { acc, b -> acc * 256 + b } / 10.0 }
            // Engine fuel rate, 0.02 g/s per bit; bytes 2-3 (vehicle fuel rate) are not used.
            "9D" -> reading(SensorType.FUEL_RATE, 2) { (it[0] * 256 + it[1]) / 50.0 }
            "8E" -> reading(SensorType.ENGINE_FRICTION_TORQUE, 1) { it[0] - 125.0 }
            "3E" -> reading(SensorType.CATALYST_TEMP_DOWNSTREAM, 2) { (it[0] * 256 + it[1]) / 10.0 - 40.0 }
            "67" -> sensors(SensorType.COOLANT_TEMP_1, SensorType.COOLANT_TEMP_2)
            "68" -> sensors(SensorType.INTAKE_TEMP_1, SensorType.INTAKE_TEMP_2)
            else -> ObdParseResult.Malformed("Unsupported PID: $pid")
        }
    }

    /**
     * The raw data bytes a positive Mode 01 response carries for [command] ("41 0C 1A F8" gives 1A F8),
     * or null if there are none.
     */
    fun dataBytes(command: String, rawResponse: String): List<Int>? =
        payloadAfter(joinMultiFrame(responseLines(rawResponse)), "41${clean(command).drop(2)}")?.let(::hexToBytes)

    /**
     * Parses a Mode 22 (UDS ReadDataByIdentifier) response for [command] (e.g. "221003").
     * Returns the raw data bytes; scaling is DID-specific and must be verified per vehicle.
     */
    fun parseUds(command: String, rawResponse: String): ObdParseResult {
        val cmd = clean(command)
        if (!Regex("^22[0-9A-F]{4}$").matches(cmd)) return ObdParseResult.Malformed("Not a Mode 22 command: $command")
        val did = cmd.substring(2)

        val lines = responseLines(rawResponse)
        classifyNonData(lines)?.let { return it }

        // Negative response: 7F 22 <code>
        lines.firstOrNull { it.startsWith("7F22") }?.let { line ->
            val code = hexToBytes(line.substring(4))?.firstOrNull()
                ?: return ObdParseResult.Malformed("Invalid negative response: $line")
            return ObdParseResult.NegativeResponse("22", code)
        }

        val data = payloadAfter(lines, "62$did")
            ?: return ObdParseResult.Malformed("No 62$did response in: ${lines.joinToString(" | ")}")
        val bytes = hexToBytes(data) ?: return ObdParseResult.Malformed("Invalid hex: $data")
        return ObdParseResult.UdsData(did, bytes)
    }

    private fun clean(s: String) = s.filterNot { it.isWhitespace() }.uppercase()

    /** Splits into non-empty lines, strips '>' and spaces, drops "SEARCHING..." noise. */
    private fun responseLines(raw: String): List<String> =
        raw.split('\r', '\n')
            .map { clean(it).replace(">", "") }
            .filter { it.isNotEmpty() && !it.startsWith("SEARCHING") }

    /**
     * The adapter prints an answer of more than 7 bytes as a length line and numbered lines ("009", "0: 41 68 ...",
     * "1: ..."; headers off). Joins the numbered lines into one line and cuts the padding after the announced length,
     * so the rest of the parser sees "41 68 ...". Answers without numbered lines are left as they are.
     */
    private fun joinMultiFrame(lines: List<String>): List<String> {
        val numbered = lines.filter { NUMBERED_LINE.matches(it) }
        if (numbered.isEmpty()) return lines
        val length = lines.firstOrNull { LENGTH_LINE.matches(it) }?.toInt(16)
        val joined = numbered.sortedBy { it[0].digitToInt(16) }.joinToString("") { it.substring(2) }
            .let { if (length != null && length * 2 <= it.length) it.substring(0, length * 2) else it }
        return lines.filterNot { NUMBERED_LINE.matches(it) || LENGTH_LINE.matches(it) } + joined
    }

    private val NUMBERED_LINE = Regex("^[0-9A-F]:[0-9A-F]*$")
    private val LENGTH_LINE = Regex("^[0-9A-F]{3}$")

    /** Returns NoData/AdapterError if the response carries no payload, else null. */
    private fun classifyNonData(lines: List<String>): ObdParseResult? {
        if (lines.isEmpty()) return ObdParseResult.Malformed("Empty response")
        if (lines.any { it == "NODATA" }) return ObdParseResult.NoData
        lines.firstOrNull { it in ADAPTER_ERRORS }?.let { return ObdParseResult.AdapterError(it) }
        return null
    }

    /** First line starting with [prefix] -> the rest of that line (hex data), else null. */
    private fun payloadAfter(lines: List<String>, prefix: String): String? =
        lines.firstOrNull { it.startsWith(prefix) }?.substring(prefix.length)

    private fun hexToBytes(hex: String): List<Int>? {
        if (hex.length % 2 != 0) return null
        return hex.chunked(2).map { it.toIntOrNull(16) ?: return null }
    }
}
