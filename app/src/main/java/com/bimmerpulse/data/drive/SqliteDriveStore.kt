package com.bimmerpulse.data.drive

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Drives in SQLite. The samples are stored as [SampleCodec] blocks, one per signal and minute; a block that is still
 * filling is rewritten with every append.
 */
class SqliteDriveStore(context: Context) : DriveStore {

    private val helper = Helper(context.applicationContext)
    private val mutex = Mutex()

    /** Null until first read. */
    private val list = MutableStateFlow<List<DriveInfo>?>(null)

    override val drives: Flow<List<DriveInfo>> = list
        .onStart { if (list.value == null) io { publish(helper.readableDatabase) } }
        .filterNotNull()

    override suspend fun createDrive(startedAtMs: Long, adapterName: String, isMock: Boolean): Long = io {
        val db = helper.writableDatabase
        val id = db.insertOrThrow(
            "drive", null,
            ContentValues().apply {
                put("started_at", startedAtMs)
                put("ended_at", startedAtMs)
                put("adapter", adapterName)
                put("mock", if (isMock) 1 else 0)
            }
        )
        publish(db)
        id
    }

    override suspend fun append(driveId: Long, samples: List<DriveSample>): Boolean = io {
        if (samples.isEmpty()) return@io true
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val exists = db.rawQuery("SELECT 1 FROM drive WHERE id = ?", arrayOf("$driveId")).use { it.moveToFirst() }
            if (!exists) return@io false
            var addedBytes = 0L
            for ((key, added) in samples.groupBy { it.signal to it.timeMs / BLOCK_MS }) {
                val (signal, block) = key
                val old = db.rawQuery(
                    "SELECT data FROM chunk WHERE drive_id = ? AND signal = ? AND block = ?",
                    arrayOf("$driveId", signal, "$block")
                ).use { if (it.moveToFirst()) it.getBlob(0) else null }
                val data = SampleCodec.encode(old?.let { SampleCodec.decode(signal, it) }.orEmpty() + added)
                addedBytes += data.size - (old?.size ?: 0)
                db.insertWithOnConflict(
                    "chunk", null,
                    ContentValues().apply {
                        put("drive_id", driveId)
                        put("signal", signal)
                        put("block", block)
                        put("data", data)
                    },
                    SQLiteDatabase.CONFLICT_REPLACE
                )
            }
            db.execSQL(
                "UPDATE drive SET ended_at = ?, samples = samples + ?, bytes = bytes + ? WHERE id = ?",
                arrayOf<Any>(samples.last().timeMs, samples.size, addedBytes, driveId)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        publish(db)
        true
    }

    override suspend fun samples(driveId: Long): List<DriveSample> = io {
        val result = mutableListOf<DriveSample>()
        helper.readableDatabase.rawQuery(
            "SELECT signal, data FROM chunk WHERE drive_id = ? ORDER BY block, signal", arrayOf("$driveId")
        ).use { cursor ->
            while (cursor.moveToNext()) result += SampleCodec.decode(cursor.getString(0), cursor.getBlob(1))
        }
        result.sortedBy { it.timeMs } // stable: samples of one signal keep their order
    }

    override suspend fun samples(driveId: Long, signal: String): List<DriveSample> = io {
        val result = mutableListOf<DriveSample>()
        helper.readableDatabase.rawQuery(
            "SELECT data FROM chunk WHERE drive_id = ? AND signal = ? ORDER BY block", arrayOf("$driveId", signal)
        ).use { cursor ->
            while (cursor.moveToNext()) result += SampleCodec.decode(signal, cursor.getBlob(0))
        }
        result
    }

    override suspend fun appendLocations(driveId: Long, locations: List<DriveLocation>): Boolean = io {
        if (locations.isEmpty()) return@io true
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val exists = db.rawQuery("SELECT 1 FROM drive WHERE id = ?", arrayOf("$driveId")).use { it.moveToFirst() }
            if (!exists) return@io false
            for (l in locations) {
                db.insertOrThrow(
                    "location", null,
                    ContentValues().apply {
                        put("drive_id", driveId)
                        put("time", l.timeMs)
                        put("lat", l.latitude)
                        put("lon", l.longitude)
                    }
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        publish(db) // an open drive screen reads the new positions
        true
    }

    override suspend fun locations(driveId: Long): List<DriveLocation> = io {
        helper.readableDatabase.rawQuery(
            "SELECT time, lat, lon FROM location WHERE drive_id = ? ORDER BY time, id", arrayOf("$driveId")
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(DriveLocation(c.getLong(0), c.getDouble(1), c.getDouble(2)))
            }
        }
    }

    override suspend fun delete(driveIds: Collection<Long>) = io {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            for (id in driveIds) {
                db.delete("chunk", "drive_id = ?", arrayOf("$id"))
                db.delete("location", "drive_id = ?", arrayOf("$id"))
                db.delete("drive", "id = ?", arrayOf("$id"))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        publish(db)
    }

    private fun publish(db: SQLiteDatabase) {
        list.value = db.rawQuery(
            "SELECT id, started_at, ended_at, adapter, mock, samples, bytes, " +
                "(SELECT COUNT(*) FROM location WHERE location.drive_id = drive.id) FROM drive ORDER BY started_at DESC",
            null
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        DriveInfo(
                            id = c.getLong(0),
                            startedAtMs = c.getLong(1),
                            endedAtMs = c.getLong(2),
                            adapterName = c.getString(3),
                            isMock = c.getInt(4) != 0,
                            sampleCount = c.getInt(5),
                            sizeBytes = c.getLong(6),
                            locationCount = c.getInt(7)
                        )
                    )
                }
            }
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { mutex.withLock { block() } }

    private class Helper(context: Context) : SQLiteOpenHelper(context, "drives.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE drive (id INTEGER PRIMARY KEY AUTOINCREMENT, started_at INTEGER NOT NULL, " +
                    "ended_at INTEGER NOT NULL, adapter TEXT NOT NULL, mock INTEGER NOT NULL, " +
                    "samples INTEGER NOT NULL DEFAULT 0, bytes INTEGER NOT NULL DEFAULT 0)"
            )
            db.execSQL(
                "CREATE TABLE chunk (drive_id INTEGER NOT NULL, signal TEXT NOT NULL, block INTEGER NOT NULL, " +
                    "data BLOB NOT NULL, PRIMARY KEY (drive_id, signal, block)) WITHOUT ROWID"
            )
            createLocationTable(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) createLocationTable(db)
        }

        private fun createLocationTable(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE location (id INTEGER PRIMARY KEY AUTOINCREMENT, drive_id INTEGER NOT NULL, " +
                    "time INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL)"
            )
            db.execSQL("CREATE INDEX location_drive ON location (drive_id, time)")
        }
    }

    private companion object {
        const val BLOCK_MS = 60_000L
    }
}
