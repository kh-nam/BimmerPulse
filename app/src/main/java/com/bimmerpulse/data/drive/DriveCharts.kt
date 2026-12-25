package com.bimmerpulse.data.drive

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdParseResult
import com.bimmerpulse.domain.model.SensorType
import java.util.Locale

private const val DEFAULT_MIN_HOLD_MS = 10_000L

/**
 * BMW values are read at a pace that depends on whether the dashboard is shown (see `BmwDriveReader`): a drive can
 * mix 10 s and 60 s readings, so the median gap says nothing about the slowest. Their limit is that slowest pace
 * (oil 60 s, tires 120 s) with 50 % margin for readings that come a little late.
 */
private fun minHoldMsOf(value: BmwValue): Long = when (value) {
    BmwValue.OIL_TEMP -> 90_000L
    else -> 180_000L
}

/** One value of a chart: [elapsedMs] since the first sample of the drive (any signal). */
data class ChartPoint(val elapsedMs: Long, val value: Double)

/** The decoded values of one signal over a drive. */
data class DriveChart(
    /** The signal as stored: a PID like "010C", or "<ecu>:22<did>" for a BMW value like "29:22DC98". */
    val signal: String,
    val title: String,
    val unit: String,
    /** The value holds until the next reading (slow or BMW values) instead of changing smoothly. */
    val stepped: Boolean,
    /** In time order. */
    val points: List<ChartPoint>,
    /** [holdMs] is never below this: the slowest the value is read, with some margin. */
    val minHoldMs: Long = DEFAULT_MIN_HOLD_MS
) {
    val min: Double get() = points.minOfOrNull { it.value } ?: Double.NaN
    val max: Double get() = points.maxOfOrNull { it.value } ?: Double.NaN

    /** Plain mean of the point values. */
    val average: Double get() = if (points.isEmpty()) Double.NaN else points.sumOf { it.value } / points.size

    /** A reading older than this is not shown for a later time: it may have changed since. */
    val holdMs: Long by lazy {
        val gaps = points.zipWithNext { a, b -> b.elapsedMs - a.elapsedMs }.sorted()
        maxOf(minHoldMs, if (gaps.isEmpty()) 0L else gaps[gaps.size / 2] * STALE_GAP_FACTOR)
    }

    /**
     * The value shown for a touched time: that of the last point at or before [elapsedMs]; null before the first
     * point, and null when that point is older than the staleness limit.
     */
    fun valueAt(elapsedMs: Long): Double? {
        val index = points.binarySearch { it.elapsedMs.compareTo(elapsedMs) }
        val last = if (index >= 0) index else -index - 2 // insertion point - 1
        val point = points.getOrNull(last) ?: return null
        return point.value.takeIf { elapsedMs - point.elapsedMs <= holdMs }
    }

    /**
     * The points split where no value was known: between two neighbours further apart than [holdMs] the line must
     * not be drawn. Concatenated they give [points]; empty for no points.
     */
    fun segments(): List<List<ChartPoint>> {
        if (points.isEmpty()) return emptyList()
        val result = mutableListOf<List<ChartPoint>>()
        var from = 0
        for (i in 1 until points.size) {
            if (points[i].elapsedMs - points[i - 1].elapsedMs > holdMs) {
                result += points.subList(from, i)
                from = i
            }
        }
        result += points.subList(from, points.size)
        return result
    }

    /** [segments], each reduced like [downsample] to at most [maxPoints] points. */
    fun downsampledSegments(maxPoints: Int): List<List<ChartPoint>> = segments().map { reduce(it, maxPoints) }

    /** At most [maxPoints] points that keep the extremes of every stretch they replace; all points if few enough. */
    fun downsample(maxPoints: Int): List<ChartPoint> = reduce(points, maxPoints)

    private fun reduce(points: List<ChartPoint>, maxPoints: Int): List<ChartPoint> {
        if (points.size <= maxPoints) return points
        val buckets = (maxPoints - 2) / 2
        if (buckets < 1) return listOf(points.first(), points.last()).take(maxPoints.coerceAtLeast(1))

        val interior = points.size - 2
        val kept = sortedSetOf(0, points.lastIndex)
        for (bucket in 0 until buckets) {
            val from = 1 + bucket * interior / buckets
            val to = 1 + (bucket + 1) * interior / buckets // exclusive
            if (from >= to) continue
            kept += (from until to).minBy { points[it].value }
            kept += (from until to).maxBy { points[it].value }
        }
        return kept.map { points[it] }
    }

    private companion object {
        const val STALE_GAP_FACTOR = 3L
    }
}

data class DriveCharts(
    /** Elapsed time of the last sample of the drive; 0 without samples. */
    val durationMs: Long,
    /** Only signals with at least one decodable value, in display order. */
    val charts: List<DriveChart>
)

/** The charts of a drive from its [samples] (in time order). */
fun buildDriveCharts(samples: List<DriveSample>): DriveCharts {
    if (samples.isEmpty()) return DriveCharts(0, emptyList())
    val start = samples.first().timeMs
    val charts = samples.groupBy { it.signal }.mapNotNull { (signal, group) ->
        val decoder = decoderFor(signal) ?: return@mapNotNull null
        val points = group.mapNotNull { sample ->
            decoder.decode(sample.data)?.let { ChartPoint(sample.timeMs - start, it) }
        }
        if (points.isEmpty()) null
        else DriveChart(signal, decoder.title, decoder.unit, decoder.stepped, points, decoder.minHoldMs) to decoder.order
    }
    return DriveCharts(
        durationMs = samples.last().timeMs - start,
        charts = charts.sortedBy { it.second }.map { it.first }
    )
}

private class Decoder(
    val title: String,
    val unit: String,
    val stepped: Boolean,
    val order: Int,
    val minHoldMs: Long = DEFAULT_MIN_HOLD_MS,
    val decode: (List<Int>) -> Double?
) {
    fun decode(data: List<Int>): Double? = decode.invoke(data)?.takeIf { it.isFinite() }
}

private const val BMW_ORDER_BASE = 100_000
private const val SLOW_EVERY_NTH_CYCLE = 10

private fun decoderFor(signal: String): Decoder? {
    ObdCommand.entries.firstOrNull { it.code == signal }?.let { command ->
        val index = ObdCommand.DASHBOARD.indexOf(command)
        return Decoder(
            title = readable(command.name),
            unit = unitOf(command),
            stepped = command.everyNthCycle >= SLOW_EVERY_NTH_CYCLE,
            order = if (index >= 0) index else ObdCommand.DASHBOARD.size + command.ordinal
        ) { data ->
            val response = "41 ${signal.substring(2)} " + data.joinToString(" ") { String.format(Locale.US, "%02X", it) }
            (ObdProtocolParser.parseStandard(signal, response) as? ObdParseResult.Reading)?.reading?.value
        }
    }
    val value = BmwValue.entries.firstOrNull { signal == "${it.ecu}:22${it.did}" } ?: return null
    return Decoder(
        title = readable(value.name),
        unit = if (value == BmwValue.OIL_TEMP) "°C" else "bar",
        stepped = true,
        order = BMW_ORDER_BASE + value.ordinal,
        minHoldMs = minHoldMsOf(value),
        decode = value::decode
    )
}

private fun unitOf(command: ObdCommand): String {
    val type = when (command) {
        ObdCommand.ENGINE_RPM -> SensorType.RPM
        ObdCommand.VEHICLE_SPEED -> SensorType.SPEED
        else -> SensorType.entries.firstOrNull { it.name == command.name }
    }
    return type?.unit.orEmpty()
}

private fun readable(name: String): String =
    name.lowercase(Locale.US).replace('_', ' ').replaceFirstChar { it.titlecase(Locale.US) }
