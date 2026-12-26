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

/**
 * A position nearer than this to another says nothing about the direction: phone GPS drifts more than 5 m between
 * fixes while the car is stopped.
 */
const val MIN_HEADING_DISTANCE_M = 15.0

private const val EARTH_RADIUS_M = 6_371_000.0

/**
 * Direction of travel at [timeMs] in degrees (0 = north, clockwise, [0, 360)), or null if it is not known.
 *
 * It is the direction from the most recent earlier position at least [MIN_HEADING_DISTANCE_M] away to the position
 * at [timeMs] (see [locationAt]), so a stopped car keeps the direction it arrived from. With no such position (the
 * start of the drive) it is the direction to the first later one. The search does not cross a gap of more than
 * [maxGapMs] between two positions: where the car went in it is unknown.
 */
fun headingAt(locations: List<DriveLocation>, timeMs: Long, maxGapMs: Long = MAX_LOCATION_GAP_MS): Float? {
    val here = locationAt(locations, timeMs, maxGapMs) ?: return null
    val index = locations.indexOf(here).let { found ->
        // Equal positions can repeat; the selected one is the last at or before the time.
        var i = found
        while (i + 1 < locations.size && locations[i + 1].timeMs <= timeMs) i++
        i
    }

    var i = index
    while (i > 0 && locations[i].timeMs - locations[i - 1].timeMs <= maxGapMs) {
        i--
        if (distanceMeters(locations[i], here) >= MIN_HEADING_DISTANCE_M) return bearingDegrees(locations[i], here)
    }
    i = index
    while (i + 1 < locations.size && locations[i + 1].timeMs - locations[i].timeMs <= maxGapMs) {
        i++
        if (distanceMeters(here, locations[i]) >= MIN_HEADING_DISTANCE_M) return bearingDegrees(here, locations[i])
    }
    return null
}

private fun distanceMeters(a: DriveLocation, b: DriveLocation): Double {
    val lat1 = Math.toRadians(a.latitude)
    val lat2 = Math.toRadians(b.latitude)
    val dLat = lat2 - lat1
    val dLon = Math.toRadians(b.longitude - a.longitude)
    val h = Math.sin(dLat / 2).let { it * it } + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLon / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * Math.asin(Math.sqrt(h.coerceIn(0.0, 1.0)))
}

private fun bearingDegrees(from: DriveLocation, to: DriveLocation): Float {
    val lat1 = Math.toRadians(from.latitude)
    val lat2 = Math.toRadians(to.latitude)
    val dLon = Math.toRadians(to.longitude - from.longitude)
    val y = Math.sin(dLon) * Math.cos(lat2)
    val x = Math.cos(lat1) * Math.sin(lat2) - Math.sin(lat1) * Math.cos(lat2) * Math.cos(dLon)
    val degrees = (Math.toDegrees(Math.atan2(y, x)) + 360.0) % 360.0
    return degrees.toFloat().let { if (it >= 360f) 0f else it }
}
