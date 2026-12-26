package com.bimmerpulse.data.drive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Turns the stream of values read from the car into drives in the [store].
 *
 * - A drive starts with the first sample while recording is enabled.
 * - It ends with [endDrive], [setEnabled] false, or when no sample arrives for [idleEndMs]. A sample from another
 *   adapter or mode (mock/real) ends it too and starts the next one.
 * - A drive shorter than [minDurationMs] (first to last sample) is never stored. Until then its samples are only
 *   held in memory; after that they are written at least every [flushIntervalMs], and all the rest when it ends.
 * - The wall clock may be set while driving: the stored time of a value is the wall time of the drive's first value
 *   plus the time [elapsedMs] says has passed since, so durations and order stay right.
 * - A failing store never reaches the caller. If the drive being recorded was deleted, what has not been written
 *   yet starts a new one, stored only once that is [minDurationMs] long by itself.
 *
 * All methods are called on the thread of [scope]; store calls run one at a time, in order.
 *
 * @param elapsedMs a monotonic millisecond clock (it goes on while the phone sleeps).
 */
class DriveRecorder(
    private val store: DriveStore,
    private val scope: CoroutineScope,
    private val elapsedMs: () -> Long,
    private val minDurationMs: Long = 60_000,
    private val idleEndMs: Long = 300_000,
    private val flushIntervalMs: Long = 10_000
) {
    private class Drive(
        val adapterName: String,
        val isMock: Boolean,
        private val firstWallMs: Long,
        private val firstElapsedMs: Long
    ) {
        /** The stored time of the drive's first value. */
        val firstMs get() = firstWallMs

        /** Later than the first value if an earlier part of the drive was deleted. */
        var startedAtMs = firstWallMs
        var lastMs = firstWallMs

        /** The time to store for a value read when the monotonic clock says [elapsedMs]. */
        fun timeAt(elapsedMs: Long) = firstWallMs + (elapsedMs - firstElapsedMs)

        /** Null until the drive is long enough to be stored. */
        var id: Long? = null

        /** Read but not written yet, in time order. */
        val pending = mutableListOf<DriveSample>()

        /** Phone positions read but not written yet, in time order. */
        val pendingLocations = mutableListOf<DriveLocation>()
    }

    private var enabled = true
    private var current: Drive? = null

    /** 0 before the first drive, one more each time a sample starts a new one. */
    var driveNumber = 0
        private set

    private var idleJob: Job? = null
    private var flushJob: Job? = null

    /** Drives with something to write, one entry per requested write. */
    private val writes = Channel<Drive>(Channel.UNLIMITED)

    init {
        scope.launch { for (drive in writes) write(drive) }
    }

    /** Recording is enabled by default. */
    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
        if (!enabled) endDrive()
    }

    /** A value was read; [sample]'s time is wall clock time. */
    fun onSample(sample: DriveSample, adapterName: String, isMock: Boolean) {
        if (!enabled) return
        val elapsed = elapsedMs()
        current?.let {
            if (it.adapterName != adapterName || it.isMock != isMock || it.timeAt(elapsed) - it.lastMs >= idleEndMs) {
                endDrive()
            }
        }
        val drive = current ?: Drive(adapterName, isMock, sample.timeMs, elapsed).also {
            current = it
            driveNumber++
        }
        val time = drive.timeAt(elapsed)
        drive.pending.add(sample.copy(timeMs = time))
        drive.lastMs = time

        idleJob?.cancel()
        idleJob = scope.launch {
            delay(idleEndMs)
            endDrive()
        }

        if (!drive.isLongEnough()) return
        if (drive.id == null && flushJob == null) {
            writes.trySend(drive) // it just became a drive worth keeping
            scheduleFlush(drive)
        } else if (flushJob == null) {
            scheduleFlush(drive)
        }
    }

    /**
     * A phone position was read; [location]'s time is wall clock time. It is stored with the drive being recorded,
     * on the same time axis as its samples. Ignored if no drive is running or recording is disabled.
     *
     * @param measuredElapsedMs when the position was measured, on the [elapsedMs] clock; null = now.
     */
    fun onLocation(location: DriveLocation, measuredElapsedMs: Long? = null) {
        if (!enabled) return
        val drive = current ?: return
        // The time it was measured: the system may hand positions over late.
        val time = drive.timeAt(measuredElapsedMs ?: elapsedMs())
        if (time < drive.firstMs) return // from before the drive
        // The car is not being read any more (parked, adapter silent): the route would go past the charts.
        if (time - drive.lastMs > MAX_LOCATION_AFTER_SAMPLE_MS) return
        drive.pendingLocations.add(location.copy(timeMs = time))
    }

    /** The drive is over (trip ended, adapter disconnected). Does nothing if none is running. */
    fun endDrive() {
        idleJob?.cancel()
        idleJob = null
        flushJob?.cancel()
        flushJob = null
        val drive = current ?: return
        current = null
        if (drive.isLongEnough()) writes.trySend(drive)
    }

    private fun Drive.isLongEnough() = lastMs - startedAtMs >= minDurationMs

    /** Writes a little before the interval is over, so the write itself fits into it. */
    private fun scheduleFlush(drive: Drive) {
        flushJob = scope.launch {
            delay(flushIntervalMs * 9 / 10)
            flushJob = null
            writes.trySend(drive)
        }
    }

    /** What cannot be written stays pending and is tried again with the next write. */
    private suspend fun write(drive: Drive) {
        val samples = drive.pending.toList()
        if (samples.isEmpty()) {
            val id = drive.id
            if (id != null) writeLocations(drive, id)
            return
        }
        try {
            var id = drive.id
            if (id != null && store.append(id, samples)) {
                drive.pending.subList(0, samples.size).clear()
                writeLocations(drive, id)
                return
            }
            if (id != null) { // deleted: what follows is a drive of its own
                drive.id = null
                drive.startedAtMs = samples.first().timeMs
                drive.pendingLocations.removeAll { it.timeMs < drive.startedAtMs } // they belong to the deleted one
            }
            if (!drive.isLongEnough()) return
            id = create(drive)
            store.append(id, samples)
            drive.pending.subList(0, samples.size).clear()
            writeLocations(drive, id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Recording must never break what reads the car.
        }
    }

    /** A failure here only leaves the positions pending; it never reaches the samples or the caller. */
    private suspend fun writeLocations(drive: Drive, id: Long) {
        val locations = drive.pendingLocations.toList()
        if (locations.isEmpty()) return
        try {
            if (store.appendLocations(id, locations)) drive.pendingLocations.subList(0, locations.size).clear()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private suspend fun create(drive: Drive): Long =
        store.createDrive(drive.startedAtMs, drive.adapterName, drive.isMock).also { drive.id = it }
}
