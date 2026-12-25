package com.bimmerpulse.data.drive

import kotlinx.coroutines.flow.Flow

/** One value read from the car: [signal] is the request (e.g. "010C"), [data] the raw bytes after its echo. */
data class DriveSample(val timeMs: Long, val signal: String, val data: List<Int>)

/** One phone position during a drive; [timeMs] is on the same (wall clock) time axis as [DriveSample.timeMs]. */
data class DriveLocation(val timeMs: Long, val latitude: Double, val longitude: Double)

data class DriveInfo(
    val id: Long,
    val startedAtMs: Long,
    /** Time of the last stored sample. */
    val endedAtMs: Long,
    val adapterName: String,
    val isMock: Boolean,
    val sampleCount: Int,
    /** Stored (compressed) size of the samples. */
    val sizeBytes: Long,
    /** Stored phone positions; grows (and [DriveStore.drives] emits) with every [DriveStore.appendLocations]. */
    val locationCount: Int = 0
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

    /**
     * Adds [locations] (in time order) to a drive. Returns false, and stores nothing, if the drive does not exist.
     * Deleting a drive deletes its locations too.
     */
    suspend fun appendLocations(driveId: Long, locations: List<DriveLocation>): Boolean = false

    /** The locations of a drive in time order; empty if there are none or the drive does not exist. */
    suspend fun locations(driveId: Long): List<DriveLocation> = emptyList()

    suspend fun delete(driveIds: Collection<Long>)
}
