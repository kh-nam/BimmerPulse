package com.bimmerpulse.data.drive

import kotlinx.coroutines.flow.Flow

/** One value read from the car: [signal] is the request (e.g. "010C"), [data] the raw bytes after its echo. */
data class DriveSample(val timeMs: Long, val signal: String, val data: List<Int>)

data class DriveInfo(
    val id: Long,
    val startedAtMs: Long,
    /** Time of the last stored sample. */
    val endedAtMs: Long,
    val adapterName: String,
    val isMock: Boolean,
    val sampleCount: Int,
    /** Stored (compressed) size of the samples. */
    val sizeBytes: Long
) {
    val durationMs: Long get() = endedAtMs - startedAtMs
}

/** The recorded drives. */
interface DriveStore {
    /** Newest first. */
    val drives: Flow<List<DriveInfo>>

    /** Creates an empty drive and returns its id. */
    suspend fun createDrive(startedAtMs: Long, adapterName: String, isMock: Boolean): Long

    /**
     * Adds [samples] (in time order, later than what the drive already has) and updates its end time, count and size.
     * Returns false, and stores nothing, if the drive does not exist (any more).
     */
    suspend fun append(driveId: Long, samples: List<DriveSample>): Boolean

    /** All samples of a drive in time order; empty if it does not exist. */
    suspend fun samples(driveId: Long): List<DriveSample>

    /** The samples of one [signal] of a drive, in time order. */
    suspend fun samples(driveId: Long, signal: String): List<DriveSample> = samples(driveId).filter { it.signal == signal }

    suspend fun delete(driveIds: Collection<Long>)
}
