package com.bimmerpulse.data.drive

/** Longest time a position is still taken as the position at a later time. */
const val MAX_LOCATION_GAP_MS = 30_000L

/** A position more than this after the drive's last sample is not stored: the car is not being read any more. */
const val MAX_LOCATION_AFTER_SAMPLE_MS = 10_000L

/**
 * The position at [timeMs]: the latest of [locations] (in time order) at or before it, or null if there is none
 * or it is more than [maxGapMs] older than [timeMs].
 */
fun locationAt(locations: List<DriveLocation>, timeMs: Long, maxGapMs: Long = MAX_LOCATION_GAP_MS): DriveLocation? {
    var low = 0
    var high = locations.size // first index later than timeMs
    while (low < high) {
        val mid = (low + high) ushr 1
        if (locations[mid].timeMs <= timeMs) low = mid + 1 else high = mid
    }
    val found = locations.getOrNull(low - 1) ?: return null
    return if (timeMs - found.timeMs <= maxGapMs) found else null
}
