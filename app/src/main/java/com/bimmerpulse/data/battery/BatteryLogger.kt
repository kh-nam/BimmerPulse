package com.bimmerpulse.data.battery

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.Locale

/** The phone's battery and this process, as far as they can be read; null = not available on this phone. */
data class BatterySnapshot(
    val levelPercent: Int? = null,
    /** Charge left in the battery. */
    val chargeMah: Int? = null,
    /** Momentary current; positive = charging. */
    val currentMa: Int? = null,
    val temperatureC: Double? = null,
    val charging: Boolean? = null,
    val screenOn: Boolean? = null,
    /** CPU time this app process has used since it started. */
    val appCpuMs: Long? = null
)

/**
 * Writes battery lines to the session log while an adapter is connected, so the cost of recording a drive can be
 * compared afterwards.
 *
 * Line format: `battery level=68% charge=3337mAh current=-412mA temp=28.3C charging=no screen=off
 * dashboard=hidden recording=on cpu=12.3s requests=1234`; a value that cannot be read is written as `n/a`
 * (e.g. `level=n/a`). `dashboard` is `shown`/`hidden`, `recording` is `on`/`off`, `screen` is `on`/`off`,
 * `charging` is `yes`/`no`.
 *
 * @param read reads the current values.
 * @param requestCount commands sent to the adapter since the process started.
 * @param log appends one line to the session log.
 */
class BatteryLogger(
    private val read: () -> BatterySnapshot,
    private val dashboardVisible: () -> Boolean,
    private val recordingEnabled: () -> Boolean,
    private val requestCount: () -> Long,
    private val log: (String) -> Unit,
    private val intervalMs: Long = 60_000
) {
    /** Follows [connected] (an adapter is connected) and logs until cancelled. */
    suspend fun run(connected: Flow<Boolean>) {
        var wasConnected = false
        connected.distinctUntilChanged().collectLatest { isConnected ->
            if (isConnected) {
                wasConnected = true
                while (true) {
                    write()
                    delay(intervalMs)
                }
            } else if (wasConnected) {
                write()
            }
        }
    }

    /** A battery value or a log that cannot be reached must not end the logging. */
    private fun write() {
        val snapshot = runCatching(read).getOrDefault(BatterySnapshot())
        runCatching { log(format(snapshot)) }
    }

    private fun format(s: BatterySnapshot): String {
        fun value(v: Any?, unit: String = "") = if (v == null) "n/a" else "$v$unit"
        fun oneDecimal(v: Double?) = v?.let { String.format(Locale.US, "%.1f", it) }
        return listOf(
            "battery",
            "level=" + value(s.levelPercent, "%"),
            "charge=" + value(s.chargeMah, "mAh"),
            "current=" + value(s.currentMa, "mA"),
            "temp=" + value(oneDecimal(s.temperatureC), "C"),
            "charging=" + value(s.charging?.let { if (it) "yes" else "no" }),
            "screen=" + value(s.screenOn?.let { if (it) "on" else "off" }),
            "dashboard=" + if (dashboardVisible()) "shown" else "hidden",
            "recording=" + if (recordingEnabled()) "on" else "off",
            "cpu=" + value(oneDecimal(s.appCpuMs?.let { it / 1000.0 }), "s"),
            "requests=" + requestCount()
        ).joinToString(" ")
    }
}
