package com.bimmerpulse.data.datasource

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Simulated adapter for indoor testing. Fixed values by default (the idle values of the field logs where known);
 * with [animate] the main sensors follow a 12 s accelerate/decelerate cycle and the coolant warms up, so the
 * dashboard gauges and warnings can be checked without a car.
 */
class MockBluetoothDataSourceImpl(
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.IO),
    private val animate: Boolean = false,
    private val clockMs: () -> Long = System::currentTimeMillis
) : BluetoothDataSource {

    private val startMs = clockMs()

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: Flow<ConnectionState> = _connectionState.asStateFlow()

    private val _incomingDataStream = MutableSharedFlow<String>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val incomingDataStream: Flow<String> = _incomingDataStream.asSharedFlow()

    private var activeDevice: BluetoothDeviceModel? = null

    override fun getPairedDevices(): List<BluetoothDeviceModel> {
        return listOf(
            BluetoothDeviceModel("OBDLink CX (Mock - BMW M340i)", "00:11:22:33:44:55", isMock = true),
            BluetoothDeviceModel("Vgate iCar Pro (Mock - BMW 630i)", "AA:BB:CC:DD:EE:FF", isMock = true),
            BluetoothDeviceModel("ELM327 v1.5 (Mock Demo)", "12:34:56:78:90:AB", isMock = true)
        )
    }

    override suspend fun connect(device: BluetoothDeviceModel): Boolean {
        _connectionState.value = ConnectionState.Connecting(device.name)
        delay(600) // Simulate connection delay
        activeDevice = device
        _connectionState.value = ConnectionState.Connected(
            deviceName = device.name,
            address = device.address,
            isMock = true
        )
        return true
    }

    override suspend fun disconnect() {
        delay(200)
        activeDevice = null
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendCommand(command: String): Boolean {
        if (_connectionState.value !is ConnectionState.Connected) return false

        scope.launch {
            delay(50) // Simulate OBD query response time
            // ELM327 ignores spaces, so "AT Z" and "ATZ" are the same command.
            val cleanCmd = command.filterNot { it.isWhitespace() }.uppercase()
            val animated = if (animate) animatedResponse(cleanCmd, (clockMs() - startMs) / 1000.0) else null
            val mockResponse = animated ?: when {
                cleanCmd == "ATZ" || cleanCmd == "ATI" -> "ELM327 v1.5\r\n>"
                cleanCmd == "0100" -> "41 00 BE 3F A8 13\r\n>" // supported PIDs (protocol warm-up)
                cleanCmd.startsWith("AT") -> "OK\r\n>"
                cleanCmd == "010C" -> "41 0C 1A F8\r\n>" // 1726 RPM
                cleanCmd == "010D" -> "41 0D 50\r\n>"    // 80 km/h
                cleanCmd == "0105" -> "41 05 7B\r\n>"    // 83 °C
                cleanCmd == "0142" -> "41 42 37 2C\r\n>" // 14.124 V
                cleanCmd == "0104" -> "41 04 16\r\n>"    // 8.6 % load
                cleanCmd == "010B" -> "41 0B 5D\r\n>"    // 93 kPa manifold
                cleanCmd == "0133" -> "41 33 66\r\n>"    // 102 kPa barometric
                cleanCmd == "0123" -> "41 23 06 5D\r\n>" // 16290 kPa fuel rail
                cleanCmd == "0162" -> "41 62 83\r\n>"    // 6 % torque (field log)
                cleanCmd == "010F" -> "41 0F 59\r\n>"    // 49 °C intake air (field log)
                cleanCmd == "0146" -> "41 46 3F\r\n>"    // 23 °C ambient (field log)
                cleanCmd == "0111" -> "41 11 23\r\n>"    // 13.7 % throttle (field log)
                cleanCmd == "0149" -> "41 49 00\r\n>"    // 0 % pedal
                cleanCmd == "010E" -> "41 0E 8A\r\n>"    // 5 ° timing
                cleanCmd == "012F" -> "41 2F A6\r\n>"    // 65 % fuel
                cleanCmd == "013C" -> "41 3C 12 C0\r\n>" // 440 °C catalyst
                cleanCmd == "0106" -> "41 06 81\r\n>"    // +0.8 % short term trim
                cleanCmd == "0107" -> "41 07 7E\r\n>"    // -1.6 % long term trim
                cleanCmd == "0144" -> "41 44 80 00\r\n>" // lambda 1.00
                cleanCmd == "0143" -> "41 43 00 33\r\n>" // 20 % absolute load
                cleanCmd == "011F" -> "41 1F 02 58\r\n>" // 600 s run time
                cleanCmd == "01A6" -> odometerResponse()
                cleanCmd == "019D" -> "41 9D 00 0B 00 0B\r\n>" // 0.22 g/s fuel rate (field log)
                cleanCmd == "018E" -> "41 8E 81\r\n>"          // 4 % engine friction (field log)
                cleanCmd == "013E" -> "41 3E 0F A0\r\n>"       // 360 °C catalyst, downstream
                cleanCmd == "0167" -> "41 67 03 85 89\r\n>"    // 93 / 97 °C coolant sensors (field log)
                cleanCmd == "0168" -> "41 68 03 55 5B 00 00 00 00\r\n>" // 45 / 51 °C intake sensors (field log)
                // Mode 22 (UDS ReadDataByIdentifier): positive response = 62 + DID + data.
                // The DID values are placeholders; real BMW DIDs are verified in Step 2+.
                cleanCmd.length == 6 && cleanCmd.startsWith("22") ->
                    "62 ${cleanCmd.substring(2, 4)} ${cleanCmd.substring(4, 6)} 50\r\n>"
                cleanCmd.startsWith("01") && cleanCmd.length == 4 -> "41 ${cleanCmd.substring(2)} 00\r\n>"
                else -> "NO DATA\r\n>"
            }
            _incomingDataStream.emit(mockResponse)
        }
        return true
    }

    /** A made-up total distance that grows by 1 km a minute. */
    private fun odometerResponse(): String {
        val tenthsKm = MOCK_ODOMETER_START_TENTHS_KM + (clockMs() - startMs) / MOCK_MS_PER_TENTH_KM
        val bytes = listOf(24, 16, 8, 0).joinToString(" ") { "%02X".format((tenthsKm shr it) and 0xFF) }
        return "41 A6 $bytes\r\n>"
    }

    /** Animated value for the dashboard PIDs at [seconds] since creation; null for everything else. */
    private fun animatedResponse(cmd: String, seconds: Double): String? {
        val throttle = (1 - cos(2 * PI * seconds / CYCLE_SECONDS)) / 2 // 0..1..0
        fun one(pid: String, value: Double) = "41 $pid %02X\r\n>".format(value.roundToInt().coerceIn(0, 0xFF))
        fun two(pid: String, value: Double): String {
            val raw = value.roundToInt().coerceIn(0, 0xFFFF)
            return "41 $pid %02X %02X\r\n>".format(raw shr 8, raw and 0xFF)
        }
        return when (cmd) {
            "010C" -> two("0C", (750 + throttle * 5_000) * 4)
            "010D" -> one("0D", throttle * 140)
            "010B" -> one("0B", 35 + throttle * 165)
            "0104" -> one("04", (15 + throttle * 80) * 255 / 100)
            "0123" -> two("23", (50 + throttle * 300) * 10) // bar * 10 = kPa / 10
            "0105" -> one("05", minOf(90.0, 45 + seconds * 0.5) + 40)
            "0133" -> one("33", 101.0)
            "0142" -> two("42", 14_100.0)
            "0111" -> one("11", (14 + throttle * 80) * 255 / 100)
            "0149" -> one("49", throttle * 95 * 255 / 100)
            "010E" -> one("0E", (12 - throttle * 9 + 64) * 2)
            "0143" -> two("43", (20 + throttle * 160) * 255 / 100)
            "0162" -> one("62", 125 + 5 + throttle * 85)
            "0144" -> two("44", (1.0 - throttle * 0.15) * 32_768)
            "0106" -> one("06", 128 + (throttle * 6 - 3) * 128 / 100)
            "010F" -> one("0F", 35 + throttle * 15 + 40)
            "013C" -> two("3C", (400 + throttle * 400 + 40) * 10)
            "013E" -> two("3E", (300 + throttle * 300 + 40) * 10)
            "019D" -> {
                val raw = ((0.2 + throttle * 3.0) * 50).roundToInt()
                "41 9D %02X %02X %02X %02X\r\n>".format(raw shr 8, raw and 0xFF, raw shr 8, raw and 0xFF)
            }
            "018E" -> one("8E", 125 + 3 + throttle * 5)
            "0167" -> {
                val coolant = minOf(90.0, 45 + seconds * 0.5) + 40
                "41 67 03 %02X %02X\r\n>".format(coolant.roundToInt(), (coolant + 3).roundToInt())
            }
            "0168" -> {
                val intake = 40 + 25 + throttle * 15
                "41 68 03 %02X %02X 00 00 00 00\r\n>".format(intake.roundToInt(), (intake + 5).roundToInt())
            }
            "011F" -> two("1F", seconds)
            else -> null
        }
    }

    private companion object {
        const val CYCLE_SECONDS = 12.0
        const val MOCK_ODOMETER_START_TENTHS_KM = 100_000L // 10000.0 km
        const val MOCK_MS_PER_TENTH_KM = 6_000L
    }
}
