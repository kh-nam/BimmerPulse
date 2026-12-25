package com.bimmerpulse.data.drive

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** [DriveStore] in memory, which can be made slow or failing. */
class InMemoryDriveStore : DriveStore {
    private val info = linkedMapOf<Long, DriveInfo>()
    private val stored = mutableMapOf<Long, MutableList<DriveSample>>()
    private val list = MutableStateFlow<List<DriveInfo>>(emptyList())
    private var nextId = 1L

    /** Every call throws, like a broken database. */
    var failing = false
    var failDelete = false

    /** Only the two location calls throw. */
    var failLocations = false
    private val storedLocations = mutableMapOf<Long, MutableList<DriveLocation>>()

    /** Virtual time each write takes. */
    var writeDelayMs = 0L
    var createCalls = 0
    var maxCallsAtOnce = 0
    private var callsNow = 0

    override val drives: Flow<List<DriveInfo>> = list

    /** The stored drives, newest first. */
    val all: List<DriveInfo> get() = list.value

    fun stored(driveId: Long): List<DriveSample> = stored[driveId].orEmpty().toList()

    fun storedLocations(driveId: Long): List<DriveLocation> = storedLocations[driveId].orEmpty().toList()

    /** Puts locations into a drive that is already in the store. */
    fun seedLocations(driveId: Long, locations: List<DriveLocation>) {
        addLocations(driveId, locations)
    }

    /** Stores [locations] with the drive and counts them in its [DriveInfo.locationCount]. */
    private fun addLocations(driveId: Long, locations: List<DriveLocation>) {
        storedLocations.getOrPut(driveId) { mutableListOf() }.addAll(locations)
        val drive = info[driveId] ?: return
        if (locations.isEmpty()) return
        info[driveId] = drive.copy(locationCount = drive.locationCount + locations.size)
        publish()
    }

    /** Puts a ready-made drive into the store. */
    fun seed(startedAtMs: Long, samples: List<DriveSample> = emptyList(), isMock: Boolean = false): DriveInfo {
        val id = nextId++
        stored[id] = samples.toMutableList()
        info[id] = DriveInfo(
            id, startedAtMs, samples.lastOrNull()?.timeMs ?: (startedAtMs + 60_000), "OBDLink", isMock, samples.size,
            samples.size * 3L
        )
        publish()
        return info.getValue(id)
    }

    override suspend fun createDrive(startedAtMs: Long, adapterName: String, isMock: Boolean): Long = call {
        createCalls++
        val id = nextId++
        info[id] = DriveInfo(id, startedAtMs, startedAtMs, adapterName, isMock, 0, 0)
        stored[id] = mutableListOf()
        publish()
        id
    }

    override suspend fun append(driveId: Long, samples: List<DriveSample>): Boolean = call {
        val drive = info[driveId] ?: return@call false
        val all = stored.getValue(driveId)
        all.addAll(samples)
        info[driveId] = drive.copy(
            endedAtMs = all.lastOrNull()?.timeMs ?: drive.endedAtMs, sampleCount = all.size, sizeBytes = all.size * 3L
        )
        publish()
        true
    }

    override suspend fun samples(driveId: Long): List<DriveSample> {
        check(!failing) { "database is broken" }
        return stored(driveId)
    }

    override suspend fun appendLocations(driveId: Long, locations: List<DriveLocation>): Boolean = call {
        check(!failLocations) { "location table is broken" }
        if (info[driveId] == null) return@call false
        addLocations(driveId, locations)
        true
    }

    override suspend fun locations(driveId: Long): List<DriveLocation> {
        check(!failing && !failLocations) { "location table is broken" }
        return storedLocations(driveId)
    }

    override suspend fun delete(driveIds: Collection<Long>) {
        check(!failing && !failDelete) { "database is broken" }
        driveIds.forEach { info.remove(it); stored.remove(it); storedLocations.remove(it) }
        publish()
    }

    private suspend fun <T> call(block: () -> T): T {
        callsNow++
        maxCallsAtOnce = maxOf(maxCallsAtOnce, callsNow)
        try {
            delay(writeDelayMs)
            check(!failing) { "database is broken" }
            return block()
        } finally {
            callsNow--
        }
    }

    private fun publish() {
        list.value = info.values.sortedByDescending { it.startedAtMs }
    }
}
