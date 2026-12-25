package com.bimmerpulse.data.drive

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DriveRecorderLocationTest {

    private class Rig(private val scope: TestScope) {
        val store = InMemoryDriveStore()
        val recorder = DriveRecorder(store, scope.backgroundScope, { scope.testScheduler.currentTime })

        /** How far the phone's wall clock has been set away from where it was; the monotonic clock is not affected. */
        var clockOffsetMs = 0L

        private var firstWall: Long? = null
        private var firstElapsed: Long? = null

        fun now() = BASE + scope.testScheduler.currentTime + clockOffsetMs

        fun value() {
            if (firstWall == null) {
                firstWall = now()
                firstElapsed = scope.testScheduler.currentTime
            }
            recorder.onSample(DriveSample(now(), "010C", listOf(0x1A, 0)), "OBDLink", false)
        }

        /** The time a value or location handed over now has on the drive's time axis. */
        fun axisNow() = firstWall!! + (scope.testScheduler.currentTime - firstElapsed!!)

        fun location(lat: Double = 37.5, lon: Double = 127.0) = DriveLocation(now(), lat, lon).also {
            recorder.onLocation(it)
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

        fun driveId() = store.all.single().id
    }

    @Test
    fun locations_during_a_long_drive_are_stored_with_it() = runTest {
        val rig = Rig(this)
        rig.value()
        val a = rig.location(37.1, 127.1)
        repeat(70) {
            delay(1_000)
            rig.value()
        }
        val b = rig.location(37.2, 127.2)
        rig.end()

        val stored = rig.store.storedLocations(rig.driveId())
        assertEquals(listOf(a, b), stored)
    }

    @Test
    fun locations_given_before_the_drive_is_long_enough_are_kept_and_written_later() = runTest {
        val rig = Rig(this)
        rig.value()
        val early = rig.location(37.1, 127.1)
        delay(10_000)
        rig.value()
        val mid = rig.location(37.2, 127.2)
        delay(60_000)
        rig.value()
        val late = rig.location(37.3, 127.3)
        rig.end()

        assertEquals(listOf(early, mid, late), rig.store.storedLocations(rig.driveId()))
    }

    @Test
    fun locations_of_a_drive_too_short_to_be_stored_are_never_stored() = runTest {
        val rig = Rig(this)
        rig.value()
        rig.location()
        delay(30_000)
        rig.value()
        rig.location()
        rig.end()
        delay(600_000)

        assertEquals(0, rig.store.createCalls)
        assertTrue(rig.store.all.isEmpty())
    }

    @Test
    fun a_location_time_is_mapped_like_a_sample_time_when_the_wall_clock_is_changed() = runTest {
        val rig = Rig(this)
        rig.drive(30)
        rig.clockOffsetMs += 3_600_000 // the phone's clock jumps an hour ahead
        delay(1_000)
        val atChange = rig.location(37.4, 127.4)
        val expectedTime = rig.axisNow()
        rig.drive(40)
        rig.end()

        val stored = rig.store.storedLocations(rig.driveId())
        assertEquals(1, stored.size)
        assertEquals(expectedTime, stored.single().timeMs)
        assertEquals(atChange.latitude, stored.single().latitude, 0.0)
        assertEquals(atChange.longitude, stored.single().longitude, 0.0)
    }

    @Test
    fun stored_locations_are_on_the_time_axis_of_the_stored_samples() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        rig.location()
        rig.end()

        val drive = rig.store.all.single()
        val location = rig.store.storedLocations(drive.id).single()
        assertTrue(location.timeMs >= drive.startedAtMs)
        assertTrue(location.timeMs <= drive.endedAtMs)
    }

    @Test
    fun a_location_without_a_running_drive_is_ignored_and_starts_no_drive() = runTest {
        val rig = Rig(this)
        rig.recorder.onLocation(DriveLocation(BASE, 37.0, 127.0))
        runCurrent()
        delay(600_000)

        assertEquals(0, rig.store.createCalls)
        assertTrue(rig.store.all.isEmpty())
    }

    @Test
    fun a_location_before_a_drive_does_not_end_up_in_the_next_drive() = runTest {
        val rig = Rig(this)
        rig.recorder.onLocation(DriveLocation(BASE, 37.0, 127.0))
        delay(1_000)
        rig.drive(70)
        rig.end()

        assertTrue(rig.store.storedLocations(rig.driveId()).isEmpty())
    }

    @Test
    fun a_location_while_disabled_is_ignored() = runTest {
        val rig = Rig(this)
        rig.recorder.setEnabled(false)
        rig.recorder.onLocation(DriveLocation(BASE, 37.0, 127.0))
        rig.drive(120)
        rig.end()

        assertEquals(0, rig.store.createCalls)
        assertTrue(rig.store.all.isEmpty())
    }

    @Test
    fun a_failing_store_never_makes_recording_throw() = runTest {
        val rig = Rig(this)
        rig.store.failing = true
        rig.drive(70)
        rig.location()
        rig.end()
        delay(600_000)
        rig.location()
        rig.end()

        assertTrue(rig.store.all.isEmpty())
    }

    @Test
    fun samples_are_still_stored_when_storing_locations_fails() = runTest {
        val rig = Rig(this)
        rig.store.failLocations = true
        rig.value()
        rig.location()
        repeat(70) {
            delay(1_000)
            rig.value()
        }
        rig.location()
        rig.end()

        val drive = rig.store.all.single()
        assertTrue(drive.sampleCount > 0)
        assertEquals(drive.sampleCount, rig.store.stored(drive.id).size)
        assertTrue(rig.store.storedLocations(drive.id).isEmpty())
    }

    @Test
    fun deleting_a_drive_removes_its_locations() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        rig.location()
        rig.end()
        val id = rig.driveId()
        assertEquals(1, rig.store.storedLocations(id).size)

        rig.store.delete(listOf(id))

        assertTrue(rig.store.storedLocations(id).isEmpty())
        assertTrue(rig.store.locations(id).isEmpty())
    }

    @Test
    fun appendLocations_of_a_missing_drive_stores_nothing_and_returns_false() = runTest {
        val rig = Rig(this)

        val ok = rig.store.appendLocations(999, listOf(DriveLocation(BASE, 37.0, 127.0)))

        assertEquals(false, ok)
        assertTrue(rig.store.locations(999).isEmpty())
    }

    private companion object {
        const val BASE = 1_700_000_000_000L
    }
}
