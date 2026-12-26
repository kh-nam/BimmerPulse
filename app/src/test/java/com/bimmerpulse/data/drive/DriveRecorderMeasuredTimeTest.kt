package com.bimmerpulse.data.drive

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The recorder's clock is the test scheduler's time; the wall clock is [BASE] plus that time, so the drive's time
 * for an elapsed time `e` is `BASE + e`. A location handed over carries the wall time it was received; when it was
 * measured is given only by `measuredElapsedMs`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DriveRecorderMeasuredTimeTest {

    private class Rig(private val scope: TestScope) {
        val store = InMemoryDriveStore()
        val recorder = DriveRecorder(store, scope.backgroundScope, { scope.testScheduler.currentTime })

        fun elapsed() = scope.testScheduler.currentTime
        fun now() = BASE + elapsed()

        /** The elapsed time of the latest value handed over. */
        var lastSampleElapsed = 0L

        fun value() {
            lastSampleElapsed = elapsed()
            recorder.onSample(DriveSample(now(), "010C", listOf(0x1A, 0)), "OBDLink", false)
        }

        fun location(lat: Double, measuredElapsedMs: Long?, lon: Double = 127.0) = DriveLocation(now(), lat, lon).also {
            recorder.onLocation(it, measuredElapsedMs)
        }

        suspend fun drive(seconds: Int) {
            value()
            repeat(seconds) {
                delay(1_000)
                value()
            }
        }

        fun end() {
            recorder.endDrive()
            scope.testScheduler.runCurrent()
        }

        fun stored() = store.storedLocations(store.all.single().id)
    }

    // ---- requirement 10: the stored time is the measured time ----

    @Test
    fun a_position_is_stored_at_the_time_it_was_measured() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(4_000)
        val measured = rig.elapsed() - 2_000
        rig.location(37.5, measured)
        rig.end()

        val stored = rig.stored().single { it.latitude == 37.5 }
        assertEquals(BASE + measured, stored.timeMs)
    }

    @Test
    fun positions_measured_during_the_drive_keep_their_measured_times() = runTest {
        val rig = Rig(this)
        rig.drive(30)
        delay(500)
        val firstMeasured = rig.elapsed() - 1_500
        rig.location(37.1, firstMeasured)
        rig.drive(40)
        delay(800)
        val secondMeasured = rig.elapsed() - 700
        rig.location(37.2, secondMeasured)
        rig.drive(5)
        rig.end()

        val stored = rig.stored()
        assertEquals(BASE + firstMeasured, stored.single { it.latitude == 37.1 }.timeMs)
        assertEquals(BASE + secondMeasured, stored.single { it.latitude == 37.2 }.timeMs)
    }

    @Test
    fun without_a_measured_time_a_position_is_stored_at_the_time_it_was_received() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(4_000)
        val received = rig.elapsed()
        rig.location(37.5, measuredElapsedMs = null)
        rig.end()

        assertEquals(BASE + received, rig.stored().single { it.latitude == 37.5 }.timeMs)
    }

    @Test
    fun the_one_argument_call_stores_a_position_at_the_time_it_was_received() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(4_000)
        val received = rig.elapsed()
        rig.recorder.onLocation(DriveLocation(rig.now(), 37.5, 127.0))
        rig.end()

        assertEquals(BASE + received, rig.stored().single { it.latitude == 37.5 }.timeMs)
    }

    // ---- requirement 11: measured before the drive's first sample ----

    @Test
    fun a_position_measured_before_the_first_sample_is_not_stored() = runTest {
        val rig = Rig(this)
        delay(5_000)
        rig.value() // the first sample, at 5 s
        delay(500)
        rig.location(37.1, measuredElapsedMs = 2_000)
        rig.drive(70)
        rig.end()

        val stored = rig.stored()
        assertFalse("stored $stored", stored.any { it.latitude == 37.1 })
        val drive = rig.store.all.single()
        assertTrue("stored $stored before the drive start ${drive.startedAtMs}",
            stored.all { it.timeMs >= drive.startedAtMs })
    }

    @Test
    fun a_position_measured_at_the_first_sample_or_later_is_stored() = runTest {
        val rig = Rig(this)
        delay(5_000)
        rig.value() // the first sample, at 5 s
        delay(1_500)
        rig.location(37.1, measuredElapsedMs = 5_500)
        rig.drive(70)
        rig.end()

        val stored = rig.stored().single { it.latitude == 37.1 }
        assertEquals(BASE + 5_500, stored.timeMs)
    }

    // ---- requirement 12: the limit after the last sample uses the measured time ----

    @Test
    fun a_position_received_late_but_measured_soon_after_the_last_sample_is_stored() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        val last = rig.lastSampleElapsed
        delay(12_000)
        rig.location(37.9, measuredElapsedMs = last + 3_000)
        rig.end()

        val stored = rig.stored()
        assertTrue("stored $stored", stored.any { it.latitude == 37.9 })
        assertEquals(BASE + last + 3_000, stored.single { it.latitude == 37.9 }.timeMs)
    }

    @Test
    fun a_position_measured_more_than_the_limit_after_the_last_sample_is_not_stored() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        val last = rig.lastSampleElapsed
        delay(12_000)
        rig.location(37.9, measuredElapsedMs = last + 11_000)
        rig.end()

        val stored = rig.stored()
        assertFalse("stored $stored", stored.any { it.latitude == 37.9 })
    }

    @Test
    fun a_position_measured_exactly_the_limit_after_the_last_sample_is_stored() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        val last = rig.lastSampleElapsed
        delay(MAX_LOCATION_AFTER_SAMPLE_MS + 2_000)
        rig.location(37.9, measuredElapsedMs = last + MAX_LOCATION_AFTER_SAMPLE_MS)
        rig.end()

        val stored = rig.stored()
        assertTrue("stored $stored", stored.any { it.latitude == 37.9 })
    }

    private companion object {
        const val BASE = 1_700_000_000_000L
    }
}
