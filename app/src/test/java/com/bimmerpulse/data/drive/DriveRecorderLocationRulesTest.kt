package com.bimmerpulse.data.drive

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DriveRecorderLocationRulesTest {

    private class Rig(private val scope: TestScope) {
        val store = InMemoryDriveStore()
        val recorder = DriveRecorder(store, scope.backgroundScope, { scope.testScheduler.currentTime })

        fun now() = BASE + scope.testScheduler.currentTime

        /** Wall time of the latest value handed over; with an unchanged clock this is its time on the drive's axis. */
        var lastSampleMs = 0L

        fun value() {
            lastSampleMs = now()
            recorder.onSample(DriveSample(now(), "010C", listOf(0x1A, 0)), "OBDLink", false)
        }

        fun location(lat: Double, lon: Double = 127.0) = DriveLocation(now(), lat, lon).also {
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

        fun latitudes(driveId: Long) = store.storedLocations(driveId).map { it.latitude }
    }

    // ---- requirement 1: no location too long after the latest sample ----

    @Test
    fun a_location_more_than_the_limit_after_the_latest_sample_is_not_stored() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(MAX_LOCATION_AFTER_SAMPLE_MS + 1)
        rig.location(37.9)
        rig.end()

        val drive = rig.store.all.single()
        assertFalse("stored ${rig.store.storedLocations(drive.id)}", 37.9 in rig.latitudes(drive.id))
    }

    @Test
    fun a_location_exactly_the_limit_after_the_latest_sample_is_stored() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(MAX_LOCATION_AFTER_SAMPLE_MS)
        val at = rig.location(37.9)
        rig.end()

        val drive = rig.store.all.single()
        assertEquals(rig.lastSampleMs + MAX_LOCATION_AFTER_SAMPLE_MS, at.timeMs)
        assertTrue("stored ${rig.store.storedLocations(drive.id)}", 37.9 in rig.latitudes(drive.id))
    }

    @Test
    fun a_location_just_after_a_sample_is_stored() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(1_000)
        rig.location(37.5)
        rig.end()

        assertTrue(37.5 in rig.latitudes(rig.store.all.single().id))
    }

    @Test
    fun once_a_new_sample_arrives_later_locations_are_stored_again() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(MAX_LOCATION_AFTER_SAMPLE_MS + 5_000)
        rig.location(37.1) // too late after the latest sample
        delay(1_000)
        rig.value()
        rig.location(37.2)
        rig.drive(5)
        rig.end()

        val latitudes = rig.latitudes(rig.store.all.single().id)
        assertFalse("stored $latitudes", 37.1 in latitudes)
        assertTrue("stored $latitudes", 37.2 in latitudes)
    }

    @Test
    fun a_location_too_late_after_a_sample_before_the_drive_is_long_enough_is_not_stored_either() = runTest {
        val rig = Rig(this)
        rig.drive(20)
        delay(MAX_LOCATION_AFTER_SAMPLE_MS + 1)
        rig.location(37.1)
        delay(1_000)
        rig.value()
        rig.location(37.2)
        rig.drive(70)
        rig.end()

        val latitudes = rig.latitudes(rig.store.all.single().id)
        assertFalse("stored $latitudes", 37.1 in latitudes)
        assertTrue("stored $latitudes", 37.2 in latitudes)
    }

    @Test
    fun stored_locations_are_never_more_than_the_limit_after_the_drive_end() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        repeat(30) {
            delay(1_000)
            rig.location(38.0 + it / 100.0)
        }
        rig.end()

        val drive = rig.store.all.single()
        val stored = rig.store.storedLocations(drive.id)
        assertTrue("nothing stored", stored.isNotEmpty())
        assertTrue("stored $stored, drive ended at ${drive.endedAtMs}",
            stored.all { it.timeMs <= drive.endedAtMs + MAX_LOCATION_AFTER_SAMPLE_MS })
    }

    // ---- requirement 2: a drive that replaces a deleted one ----

    @Test
    fun a_location_that_failed_to_be_written_does_not_go_into_the_drive_after_a_deleted_one() = runTest {
        val rig = Rig(this)
        rig.drive(75)
        runCurrent()
        val deleted = rig.store.all.single().id

        rig.store.failLocations = true
        rig.location(37.1)
        rig.drive(30) // writes of the location fail meanwhile
        runCurrent()
        rig.store.delete(listOf(deleted))
        rig.store.failLocations = false

        delay(1_000)
        rig.drive(70)
        rig.location(37.2)
        rig.drive(70)
        rig.end()

        val drive = rig.store.all.single()
        assertNotEquals(deleted, drive.id)
        val stored = rig.store.storedLocations(drive.id)
        assertTrue("stored $stored before the drive start ${drive.startedAtMs}",
            stored.all { it.timeMs >= drive.startedAtMs })
        assertFalse("stored $stored", stored.any { it.latitude == 37.1 })
        assertTrue("stored $stored", stored.any { it.latitude == 37.2 })
    }

    @Test
    fun a_location_still_waiting_when_the_drive_is_deleted_is_not_before_the_new_drive_start() = runTest {
        val rig = Rig(this)
        rig.drive(75)
        runCurrent()
        val deleted = rig.store.all.single().id

        rig.location(37.1) // not written yet
        rig.store.delete(listOf(deleted))

        delay(1_000)
        rig.drive(150)
        rig.end()

        val drive = rig.store.all.single()
        assertNotEquals(deleted, drive.id)
        val stored = rig.store.storedLocations(drive.id)
        assertTrue("stored $stored before the drive start ${drive.startedAtMs}",
            stored.all { it.timeMs >= drive.startedAtMs })
    }

    // ---- requirement 3: the location count of a drive ----

    @Test
    fun appendLocations_grows_the_location_count_and_emits_the_drives() = runTest {
        val store = InMemoryDriveStore()
        val id = store.createDrive(BASE, "OBDLink", false)
        val emitted = mutableListOf<List<DriveInfo>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { store.drives.collect { emitted.add(it) } }
        assertEquals(0, emitted.last().single().locationCount)

        assertTrue(store.appendLocations(id, listOf(DriveLocation(BASE, 37.0, 127.0), DriveLocation(BASE + 1, 37.1, 127.0))))
        assertEquals(2, emitted.last().single { it.id == id }.locationCount)

        assertTrue(store.appendLocations(id, listOf(DriveLocation(BASE + 2, 37.2, 127.0))))
        assertEquals(3, emitted.last().single { it.id == id }.locationCount)
        assertEquals(3, store.all.single().locationCount)
    }

    @Test
    fun appending_locations_to_one_drive_does_not_change_the_count_of_another() = runTest {
        val store = InMemoryDriveStore()
        val a = store.createDrive(BASE, "OBDLink", false)
        val b = store.createDrive(BASE + 100_000, "OBDLink", false)

        store.appendLocations(a, listOf(DriveLocation(BASE, 37.0, 127.0)))

        assertEquals(1, store.all.single { it.id == a }.locationCount)
        assertEquals(0, store.all.single { it.id == b }.locationCount)
    }

    @Test
    fun a_failed_appendLocations_does_not_change_the_count() = runTest {
        val store = InMemoryDriveStore()
        val id = store.createDrive(BASE, "OBDLink", false)
        store.failLocations = true

        runCatching { store.appendLocations(id, listOf(DriveLocation(BASE, 37.0, 127.0))) }

        assertEquals(0, store.all.single().locationCount)
    }

    @Test
    fun a_recorded_drive_counts_its_stored_locations() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        rig.location(37.1)
        rig.drive(15)
        rig.location(37.2)
        rig.drive(5)
        rig.end()

        val drive = rig.store.all.single()
        assertEquals(rig.store.storedLocations(drive.id).size, drive.locationCount)
        assertTrue(drive.locationCount > 0)
    }

    private companion object {
        const val BASE = 1_700_000_000_000L
    }
}
