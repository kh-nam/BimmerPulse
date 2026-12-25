package com.bimmerpulse.data.drive

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DriveRecorderTest {

    private class Rig(private val scope: TestScope) {
        val store = InMemoryDriveStore()
        val recorder = DriveRecorder(store, scope.backgroundScope, { scope.testScheduler.currentTime })

        /** Everything handed to the recorder. */
        val fed = mutableListOf<DriveSample>()

        /** The monotonic time at which each of [fed] was handed over. */
        private val fedElapsed = mutableListOf<Long>()

        /** How far the phone's wall clock has been set away from where it was; the monotonic clock is not affected. */
        var clockOffsetMs = 0L

        fun now() = BASE + scope.testScheduler.currentTime + clockOffsetMs

        /** [fed] as one drive stores it: the first value's wall time plus the monotonic time since then. */
        fun fedOnMonotonicTime() = fed.mapIndexed { i, sample ->
            sample.copy(timeMs = fed.first().timeMs + (fedElapsed[i] - fedElapsed.first()))
        }

        fun value(signal: String = "010C", adapter: String = "OBDLink", mock: Boolean = false): DriveSample {
            val sample = DriveSample(now(), signal, listOf(0x1A, fed.size and 0xFF))
            fed.add(sample)
            fedElapsed.add(scope.testScheduler.currentTime)
            recorder.onSample(sample, adapter, mock)
            return sample
        }

        /** One value per second for [seconds]; the first and last one are that far apart. */
        suspend fun drive(seconds: Int, adapter: String = "OBDLink", mock: Boolean = false): List<DriveSample> {
            val from = fed.size
            value(adapter = adapter, mock = mock)
            repeat(seconds) {
                delay(1_000)
                value(adapter = adapter, mock = mock)
            }
            return fed.drop(from)
        }

        fun end() {
            recorder.endDrive()
            scope.testScheduler.runCurrent()
        }

        /** Drives in the order they were recorded. */
        fun drives() = store.all.reversed()
        fun samplesOfDrive(index: Int) = store.stored(drives()[index].id)
    }

    // ---- which drives are stored ----

    @Test
    fun a_drive_of_one_minute_is_stored_with_every_value() = runTest {
        val rig = Rig(this)
        rig.value("010C")
        rig.value("010D") // same millisecond
        repeat(60) {
            delay(1_000)
            rig.value("010C")
            rig.value("010D")
        }
        rig.end()

        val drive = rig.drives().single()
        assertEquals(rig.fed, rig.samplesOfDrive(0))
        assertEquals(rig.fed.first().timeMs, drive.startedAtMs)
        assertEquals(rig.fed.last().timeMs, drive.endedAtMs)
        assertEquals("OBDLink", drive.adapterName)
        assertFalse(drive.isMock)
    }

    @Test
    fun a_drive_shorter_than_one_minute_is_never_stored() = runTest {
        val rig = Rig(this)
        rig.value()
        delay(30_000)
        rig.value()
        delay(29_999)
        rig.value()
        rig.end()
        delay(600_000)

        assertEquals(0, rig.store.createCalls)
        assertTrue(rig.store.all.isEmpty())
    }

    @Test
    fun a_mock_drive_is_stored_and_marked_as_mock() = runTest {
        val rig = Rig(this)
        rig.drive(70, adapter = "Mock", mock = true)
        rig.end()

        assertTrue(rig.drives().single().isMock)
    }

    // ---- where a drive ends ----

    @Test
    fun values_after_the_end_of_a_drive_start_a_new_one() = runTest {
        val rig = Rig(this)
        val first = rig.drive(70)
        rig.end()
        delay(1_000)
        val second = rig.drive(70)
        rig.end()

        assertEquals(2, rig.drives().size)
        assertEquals(first, rig.samplesOfDrive(0))
        assertEquals(second, rig.samplesOfDrive(1))
    }

    @Test
    fun ending_without_a_running_drive_does_nothing() = runTest {
        val rig = Rig(this)
        rig.end()
        rig.drive(70)
        rig.end()
        rig.end()

        assertEquals(1, rig.store.createCalls)
    }

    @Test
    fun a_gap_under_five_minutes_continues_the_same_drive() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(299_000)
        rig.drive(10)
        rig.end()

        assertEquals(1, rig.drives().size)
        assertEquals(rig.fed, rig.samplesOfDrive(0))
    }

    @Test
    fun five_minutes_without_a_value_end_the_drive() = runTest {
        val rig = Rig(this)
        val first = rig.drive(70)
        delay(300_001)
        val second = rig.drive(70)
        rig.end()

        assertEquals(2, rig.drives().size)
        assertEquals(first, rig.samplesOfDrive(0))
        assertEquals(second, rig.samplesOfDrive(1))
    }

    @Test
    fun the_minute_counts_from_the_first_to_the_last_value_across_a_short_gap() = runTest {
        val rig = Rig(this)
        rig.drive(20)
        delay(120_000)
        rig.drive(20)
        rig.end()

        assertEquals(rig.fed, rig.samplesOfDrive(0))
    }

    @Test
    fun two_short_drives_more_than_five_minutes_apart_are_not_added_together() = runTest {
        val rig = Rig(this)
        rig.drive(40)
        delay(360_000)
        rig.drive(40)
        rig.end()

        assertTrue(rig.store.all.isEmpty())
    }

    @Test
    fun another_adapter_ends_the_drive_and_starts_the_next() = runTest {
        val rig = Rig(this)
        val first = rig.drive(70, adapter = "OBDLink")
        delay(1_000)
        val second = rig.drive(70, adapter = "Vgate")
        rig.end()

        assertEquals(listOf("OBDLink", "Vgate"), rig.drives().map { it.adapterName })
        assertEquals(first, rig.samplesOfDrive(0))
        assertEquals(second, rig.samplesOfDrive(1))
    }

    @Test
    fun switching_between_real_and_mock_ends_the_drive() = runTest {
        val rig = Rig(this)
        val first = rig.drive(70, mock = false)
        delay(1_000)
        rig.drive(70, mock = true)
        rig.end()

        assertEquals(listOf(false, true), rig.drives().map { it.isMock })
        assertEquals(first, rig.samplesOfDrive(0))
    }

    // ---- the phone's clock is changed ----

    private fun TestScope.assertOneDriveOnMonotonicTime(rig: Rig) {
        val drive = rig.drives().single()
        val expected = rig.fedOnMonotonicTime()
        assertEquals(expected, rig.samplesOfDrive(0))
        assertEquals(expected.first().timeMs, drive.startedAtMs)
        assertEquals(expected.last().timeMs, drive.endedAtMs)
    }

    private suspend fun TestScope.driveAcrossAClockChange(changeMs: Long, secondsBefore: Int, secondsAfter: Int): Rig {
        val rig = Rig(this)
        rig.drive(secondsBefore)
        rig.clockOffsetMs += changeMs
        delay(1_000)
        rig.drive(secondsAfter)
        rig.end()
        return rig
    }

    @Test
    fun setting_the_clock_back_during_a_drive_loses_no_value_and_times_do_not_go_back() = runTest {
        val rig = driveAcrossAClockChange(changeMs = -HOUR, secondsBefore = 70, secondsAfter = 70)

        assertOneDriveOnMonotonicTime(rig)
    }

    @Test
    fun setting_the_clock_forward_during_a_drive_does_not_split_it() = runTest {
        val rig = driveAcrossAClockChange(changeMs = HOUR, secondsBefore = 70, secondsAfter = 70)

        assertOneDriveOnMonotonicTime(rig)
    }

    @Test
    fun setting_the_clock_back_does_not_shorten_a_drive_below_one_minute() = runTest {
        val rig = driveAcrossAClockChange(changeMs = -HOUR, secondsBefore = 30, secondsAfter = 40)

        assertOneDriveOnMonotonicTime(rig)
    }

    @Test
    fun setting_the_clock_forward_before_the_first_minute_is_over_keeps_the_drive_whole() = runTest {
        val rig = driveAcrossAClockChange(changeMs = HOUR, secondsBefore = 30, secondsAfter = 40)

        assertOneDriveOnMonotonicTime(rig)
    }

    @Test
    fun setting_the_clock_forward_does_not_make_a_short_drive_long_enough() = runTest {
        val rig = driveAcrossAClockChange(changeMs = 120_000, secondsBefore = 20, secondsAfter = 20)

        assertTrue(rig.store.all.isEmpty())
    }

    @Test
    fun setting_the_clock_back_does_not_keep_a_drive_going_past_five_idle_minutes() = runTest {
        val rig = Rig(this)
        val first = rig.drive(70)
        rig.clockOffsetMs -= 200_000
        delay(301_000)
        val second = rig.drive(70)
        rig.end()

        assertEquals(2, rig.drives().size)
        assertEquals(first, rig.samplesOfDrive(0))
        assertEquals(second, rig.samplesOfDrive(1))
        assertEquals(second.first().timeMs, rig.drives()[1].startedAtMs)
    }

    // ---- what survives a killed app ----

    @Test
    fun after_the_first_minute_at_most_the_last_10_seconds_are_not_stored_yet() = runTest {
        val rig = Rig(this)
        rig.value()
        repeat(150) { second ->
            delay(1_000)
            rig.value()
            runCurrent()
            if (second + 1 > 60) {
                val storedCount = rig.store.all.singleOrNull()?.let { rig.store.stored(it.id).size } ?: 0
                val oldestUnsaved = rig.fed.getOrNull(storedCount)
                if (oldestUnsaved != null) {
                    val age = rig.now() - oldestUnsaved.timeMs
                    assertTrue("at ${second + 1} s a value of ${age} ms ago is not stored", age <= 10_000)
                }
            }
        }
    }

    @Test
    fun values_are_written_even_when_no_further_value_arrives() = runTest {
        val rig = Rig(this)
        rig.drive(75)
        delay(10_001)

        assertEquals(rig.fed, rig.store.stored(rig.store.all.single().id))
    }

    @Test
    fun a_slow_store_is_written_one_call_at_a_time_and_in_order() = runTest {
        val rig = Rig(this)
        rig.store.writeDelayMs = 15_000
        val first = rig.drive(100)
        rig.end()
        val second = rig.drive(100)
        rig.end()
        delay(600_000)

        assertEquals(1, rig.store.maxCallsAtOnce)
        assertEquals(first, rig.samplesOfDrive(0))
        assertEquals(second, rig.samplesOfDrive(1))
    }

    // ---- the setting ----

    @Test
    fun nothing_is_recorded_while_disabled() = runTest {
        val rig = Rig(this)
        rig.recorder.setEnabled(false)
        rig.drive(120)
        rig.end()

        assertEquals(0, rig.store.createCalls)
    }

    @Test
    fun disabling_during_a_drive_saves_it_and_enabling_again_starts_a_new_one() = runTest {
        val rig = Rig(this)
        val first = rig.drive(70)
        rig.recorder.setEnabled(false)
        runCurrent()
        assertEquals(first, rig.samplesOfDrive(0))

        delay(1_000)
        rig.drive(30) // not recorded
        delay(1_000)
        rig.recorder.setEnabled(true)
        val second = rig.drive(70)
        rig.end()

        assertEquals(2, rig.drives().size)
        assertEquals(first, rig.samplesOfDrive(0))
        assertEquals(second, rig.samplesOfDrive(1))
    }

    @Test
    fun disabling_does_not_store_a_drive_shorter_than_one_minute() = runTest {
        val rig = Rig(this)
        rig.drive(30)
        rig.recorder.setEnabled(false)
        runCurrent()
        rig.recorder.setEnabled(true)
        delay(1_000)
        rig.drive(40) // does not add to the 30 s before
        rig.end()

        assertTrue(rig.store.all.isEmpty())
    }

    // ---- failures ----

    @Test
    fun a_failing_store_never_reaches_the_caller_and_later_drives_are_recorded() = runTest {
        val rig = Rig(this)
        rig.store.failing = true
        rig.drive(90)
        rig.end()
        delay(30_000)

        rig.store.failing = false
        val later = rig.drive(70)
        rig.end()

        assertTrue("the later drive is missing", rig.store.all.any { rig.store.stored(it.id) == later })
    }

    @Test
    fun a_store_that_fails_in_the_middle_of_a_drive_does_not_stop_the_recording() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        rig.store.failing = true
        rig.drive(30)
        rig.store.failing = false
        val after = rig.drive(60)
        rig.end()

        val stored = rig.store.all.flatMap { rig.store.stored(it.id) }
        assertTrue("values after the failure are missing", stored.containsAll(after))
    }

    @Test
    fun deleting_the_drive_being_recorded_starts_a_new_one() = runTest {
        val rig = Rig(this)
        rig.drive(75)
        runCurrent()
        val deleted = rig.store.all.single().id
        rig.store.delete(listOf(deleted))

        delay(1_000)
        val later = rig.drive(150)
        rig.end()

        val drive = rig.store.all.single()
        assertNotEquals(deleted, drive.id)
        assertEquals(later.last(), rig.store.stored(drive.id).last())
    }

    @Test
    fun what_follows_a_deleted_drive_is_not_stored_when_it_is_shorter_than_one_minute() = runTest {
        val rig = Rig(this)
        rig.drive(75)
        runCurrent()
        rig.store.delete(listOf(rig.store.all.single().id))

        delay(1_000)
        rig.drive(30)
        rig.end()
        delay(600_000)

        assertTrue("stored ${rig.store.all}", rig.store.all.isEmpty())
    }

    @Test
    fun what_follows_a_deleted_drive_is_stored_only_once_it_is_one_minute_long_by_itself() = runTest {
        val rig = Rig(this)
        rig.drive(75)
        runCurrent()
        rig.store.delete(listOf(rig.store.all.single().id))
        val deletedAt = rig.now()

        delay(1_000)
        val early = rig.drive(40)
        runCurrent()
        assertTrue("stored before it is a minute long: ${rig.store.all}", rig.store.all.isEmpty())

        delay(1_000)
        val late = rig.drive(60)
        rig.end()

        val drive = rig.store.all.single()
        val stored = rig.store.stored(drive.id)
        assertTrue("values of the deleted drive are back", stored.all { it.timeMs >= deletedAt - 10_000 })
        assertTrue("values are missing", stored.containsAll((early + late).filter { it.timeMs > deletedAt + 10_000 }))
        assertEquals(late.last(), stored.last())
        assertEquals(stored.first().timeMs, drive.startedAtMs)
        assertTrue("shorter than a minute", drive.endedAtMs - drive.startedAtMs >= 60_000)
    }

    // ---- the drive counter ----

    private fun TestScope.driveNumberAfterValue(rig: Rig, adapter: String = "OBDLink", mock: Boolean = false): Int {
        rig.value(adapter = adapter, mock = mock)
        runCurrent()
        return rig.recorder.driveNumber
    }

    @Test
    fun the_drive_number_is_zero_before_the_first_drive() = runTest {
        val rig = Rig(this)
        runCurrent()
        assertEquals(0, rig.recorder.driveNumber)

        rig.end()

        assertEquals(0, rig.recorder.driveNumber)
    }

    @Test
    fun the_first_value_starts_drive_one_and_further_values_keep_it() = runTest {
        val rig = Rig(this)
        assertEquals(1, driveNumberAfterValue(rig))

        rig.drive(70)
        delay(299_000)

        assertEquals(1, driveNumberAfterValue(rig))
    }

    @Test
    fun the_first_value_after_the_end_of_a_drive_counts_up() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        rig.end()
        rig.end()
        delay(1_000)

        assertEquals(2, driveNumberAfterValue(rig))
        rig.drive(10) // shorter than a minute, but a drive all the same
        rig.end()
        delay(1_000)
        assertEquals(3, driveNumberAfterValue(rig))
    }

    @Test
    fun a_value_after_five_idle_minutes_counts_up() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        delay(300_001)

        assertEquals(2, driveNumberAfterValue(rig))
        assertEquals(2, driveNumberAfterValue(rig))
    }

    @Test
    fun disabling_and_enabling_counts_up_with_the_next_value() = runTest {
        val rig = Rig(this)
        rig.drive(70)
        rig.recorder.setEnabled(false)
        runCurrent()
        delay(1_000)
        assertEquals("a value while disabled starts no drive", 1, driveNumberAfterValue(rig))

        rig.recorder.setEnabled(true)
        delay(1_000)

        assertEquals(2, driveNumberAfterValue(rig))
    }

    @Test
    fun another_adapter_or_mock_and_real_count_up() = runTest {
        val rig = Rig(this)
        assertEquals(1, driveNumberAfterValue(rig, adapter = "OBDLink"))
        delay(1_000)
        assertEquals(2, driveNumberAfterValue(rig, adapter = "Vgate"))
        delay(1_000)
        assertEquals(3, driveNumberAfterValue(rig, adapter = "Vgate", mock = true))
        delay(1_000)
        assertEquals(3, driveNumberAfterValue(rig, adapter = "Vgate", mock = true))
        delay(1_000)
        assertEquals(4, driveNumberAfterValue(rig, adapter = "Vgate"))
    }

    @Test
    fun changing_the_wall_clock_does_not_count_up() = runTest {
        val rig = Rig(this)
        rig.drive(10)
        rig.clockOffsetMs += HOUR
        delay(1_000)
        assertEquals(1, driveNumberAfterValue(rig))

        rig.clockOffsetMs -= 2 * HOUR
        delay(1_000)

        assertEquals(1, driveNumberAfterValue(rig))
    }

    private companion object {
        const val HOUR = 3_600_000L

        /** 2027-01-15, in ms; a multiple of 10. */
        const val BASE = 1_800_000_000_000L
    }
}
