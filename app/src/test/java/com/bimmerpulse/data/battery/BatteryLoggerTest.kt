package com.bimmerpulse.data.battery

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BatteryLoggerTest {

    private class Rig(private val scope: TestScope) {
        var snapshot = BatterySnapshot(
            levelPercent = 68, chargeMah = 3337, currentMa = -412, temperatureC = 28.3,
            charging = false, screenOn = false, appCpuMs = 12_300
        )
        var dashboard = false
        var recording = true
        var requests = 1234L
        var readFails = false
        var logFails = false
        val connected = MutableStateFlow(false)
        val lines = mutableListOf<String>()

        private val logger = BatteryLogger(
            read = { if (readFails) throw SecurityException("no battery access") else snapshot },
            dashboardVisible = { dashboard },
            recordingEnabled = { recording },
            requestCount = { requests },
            log = {
                if (logFails) throw java.io.IOException("disk full")
                lines.add(it)
            }
        )

        fun start() {
            scope.backgroundScope.launch { logger.run(connected) }
            scope.testScheduler.runCurrent()
        }

        fun connect(value: Boolean) {
            connected.value = value
            scope.testScheduler.runCurrent()
        }

        suspend fun wait(ms: Long) {
            delay(ms)
            scope.testScheduler.runCurrent()
        }
    }

    private fun assertContains(line: String, vararg parts: String) {
        parts.forEach { assertTrue("'$it' missing in: $line", line.contains(it)) }
    }

    @Test
    fun nothing_is_written_while_no_adapter_has_been_connected() = runTest {
        val rig = Rig(this)
        rig.start()
        rig.wait(600_000)

        assertTrue(rig.lines.toString(), rig.lines.isEmpty())
    }

    @Test
    fun a_line_on_connect_every_60_seconds_and_on_disconnect() = runTest {
        val rig = Rig(this)
        rig.start()
        rig.connect(true)
        assertEquals(1, rig.lines.size)

        rig.wait(59_999)
        assertEquals(1, rig.lines.size)
        rig.wait(1)
        assertEquals(2, rig.lines.size)
        rig.wait(120_000)
        assertEquals(4, rig.lines.size)

        rig.wait(10_000)
        rig.connect(false)
        assertEquals(5, rig.lines.size)

        rig.wait(600_000)
        assertEquals(5, rig.lines.size)
    }

    @Test
    fun a_reconnect_writes_again_and_counts_the_60_seconds_from_then() = runTest {
        val rig = Rig(this)
        rig.start()
        rig.connect(true)
        rig.wait(30_000)
        rig.connect(false)
        rig.wait(10_000)
        rig.connect(true)
        assertEquals(3, rig.lines.size)

        rig.wait(59_999)
        assertEquals(3, rig.lines.size)
        rig.wait(1)
        assertEquals(4, rig.lines.size)
    }

    @Test
    fun the_line_names_all_values() = runTest {
        val rig = Rig(this)
        rig.start()
        rig.connect(true)

        assertEquals(1, rig.lines.size)
        assertContains(
            rig.lines.single(),
            "battery", "level=68%", "charge=3337mAh", "current=-412mA", "temp=28.3C", "charging=no", "screen=off",
            "dashboard=hidden", "recording=on", "cpu=12.3s", "requests=1234"
        )
    }

    @Test
    fun every_line_reads_the_values_of_that_moment() = runTest {
        val rig = Rig(this)
        rig.start()
        rig.connect(true)
        rig.snapshot = rig.snapshot.copy(levelPercent = 67, charging = true, screenOn = true, currentMa = 900)
        rig.dashboard = true
        rig.recording = false
        rig.requests = 2000
        rig.wait(60_000)

        assertEquals(2, rig.lines.size)
        assertContains(
            rig.lines.last(),
            "level=67%", "charging=yes", "screen=on", "current=900mA", "dashboard=shown", "recording=off",
            "requests=2000"
        )
    }

    @Test
    fun values_that_cannot_be_read_are_written_as_na() = runTest {
        val rig = Rig(this)
        rig.snapshot = BatterySnapshot()
        rig.start()
        rig.connect(true)

        assertEquals(1, rig.lines.size)
        assertContains(
            rig.lines.single(),
            "level=n/a", "charge=n/a", "current=n/a", "temp=n/a", "charging=n/a", "screen=n/a", "cpu=n/a",
            "recording=on", "requests=1234"
        )
    }

    @Test
    fun a_failing_read_does_not_stop_the_logging() = runTest {
        val rig = Rig(this)
        rig.readFails = true
        rig.start()
        rig.connect(true)
        rig.wait(60_000)

        rig.readFails = false
        rig.wait(60_000)

        assertTrue(rig.lines.isNotEmpty())
        assertContains(rig.lines.last(), "level=68%")
    }

    @Test
    fun a_failing_write_does_not_stop_the_logging() = runTest {
        val rig = Rig(this)
        rig.logFails = true
        rig.start()
        rig.connect(true)
        rig.wait(60_000)

        rig.logFails = false
        rig.wait(60_000)

        assertEquals(1, rig.lines.size)
    }
}
