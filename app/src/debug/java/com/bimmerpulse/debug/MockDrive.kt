package com.bimmerpulse.debug

import com.bimmerpulse.data.drive.DriveLocation
import com.bimmerpulse.data.drive.DriveSample
import com.bimmerpulse.data.drive.DriveStore
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A made-up drive for looking at the route map (debug builds only): about 8 minutes through Seoul (Gangnam to
 * Jamsil and back by another road), one position every 2 s, with a 45 s gap in the positions in the middle, so the
 * marker that disappears for a touched time can be seen too.
 */
object MockDrive {
    /** Latitude, longitude. */
    private val WAYPOINTS = listOf(
        37.4979 to 127.0276, 37.5006 to 127.0364, 37.5045 to 127.0490, 37.5088 to 127.0628,
        37.5110 to 127.0780, 37.5133 to 127.1001, 37.5120 to 127.1130, 37.5050 to 127.1150,
        37.5010 to 127.1040, 37.5030 to 127.0820, 37.4995 to 127.0600, 37.4960 to 127.0420,
        37.4979 to 127.0276
    )
    private const val DURATION_MS = 8 * 60_000L
    private const val GAP_START_MS = 3 * 60_000L
    private const val GAP_END_MS = GAP_START_MS + 45_000L

    /** Stores the drive, started [endedAgoMs] before now; returns its id. */
    suspend fun create(store: DriveStore, nowMs: Long = System.currentTimeMillis(), endedAgoMs: Long = 60_000L): Long {
        val start = nowMs - endedAgoMs - DURATION_MS
        val id = store.createDrive(start, "Mock adapter", isMock = true)
        store.append(id, samples(start))
        store.appendLocations(id, locations(start))
        return id
    }

    fun locations(startMs: Long): List<DriveLocation> =
        (0..DURATION_MS step 2_000L).filter { it < GAP_START_MS || it > GAP_END_MS }.map { t ->
            val (lat, lon) = positionAt(t)
            DriveLocation(startMs + t, lat, lon)
        }

    fun samples(startMs: Long): List<DriveSample> = buildList {
        for (t in 0..DURATION_MS step 1_000L) {
            val kmh = speedKmhAt(t)
            val rpm = (800 + kmh * 28 + 250 * sin(t / 3_000.0)).roundToInt()
            val raw = rpm * 4
            add(DriveSample(startMs + t, "010C", listOf(raw / 256, raw % 256)))
            add(DriveSample(startMs + t, "010D", listOf(kmh)))
            add(DriveSample(startMs + t, "0111", listOf((kmh * 1.4).roundToInt().coerceIn(0, 255))))
            if (t % 10_000L == 0L) add(DriveSample(startMs + t, "0105", listOf(40 + 70 + (t / 60_000L).toInt())))
        }
    }

    /** Slow at the start and the end, quicker in between, with a stop in the middle of the route. */
    private fun speedKmhAt(t: Long): Int {
        val x = t.toDouble() / DURATION_MS
        val base = 70 * sin(Math.PI * x).coerceAtLeast(0.0) + 12 * cos(t / 7_000.0)
        return base.roundToInt().coerceIn(0, 110)
    }

    /** The position after [t] ms: along the waypoints at a pace that follows [speedKmhAt]'s share of the route. */
    private fun positionAt(t: Long): Pair<Double, Double> {
        val x = (1 - cos(Math.PI * t / DURATION_MS)) / 2 // 0..1, slow at both ends
        val lengths = WAYPOINTS.zipWithNext { a, b -> hypot(b.first - a.first, b.second - a.second) }
        var left = x * lengths.sum()
        for (i in lengths.indices) {
            if (left <= lengths[i] || i == lengths.lastIndex) {
                val f = (left / lengths[i]).coerceIn(0.0, 1.0)
                val (a, b) = WAYPOINTS[i] to WAYPOINTS[i + 1]
                return (a.first + (b.first - a.first) * f) to (a.second + (b.second - a.second) * f)
            }
            left -= lengths[i]
        }
        return WAYPOINTS.last()
    }
}
