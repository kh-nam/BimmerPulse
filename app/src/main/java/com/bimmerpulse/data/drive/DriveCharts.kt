package com.bimmerpulse.data.drive

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.domain.model.BmwValue
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdParseResult
import java.util.Locale

private const val DEFAULT_MIN_HOLD_MS = 10_000L

/**
 * BMW values are read at a pace that depends on whether the dashboard is shown (see `BmwDriveReader`): a drive can
 * mix 10 s and 60 s readings, so the median gap says nothing about the slowest. Their limit is that slowest pace
 * (oil 60 s, tires 120 s) with 50 % margin for readings that come a little late.
 */
private const val OIL_MIN_HOLD_MS = 90_000L
private const val TIRE_MIN_HOLD_MS = 180_000L

/** One value of a chart: [elapsedMs] since the first sample of the drive (any signal). */
data class ChartPoint(val elapsedMs: Long, val value: Double)

/** One line of a chart: [label] names it (empty for the only line of an ordinary chart). */
data class ChartLine(val label: String, val points: List<ChartPoint>) {
    /** The range of this line alone; NaN without points. Worked out once: the chart card shows it per wheel. */
    val min: Double by lazy { points.minOfOrNull { it.value } ?: Double.NaN }
    val max: Double by lazy { points.maxOfOrNull { it.value } ?: Double.NaN }
}

/** The signals of the charts that hold one line per wheel. */
const val TIRE_TEMP_SIGNAL = "tire-temp"
const val TIRE_PRESSURE_SIGNAL = "tire-pressure"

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
    val minHoldMs: Long = DEFAULT_MIN_HOLD_MS,
    /** False if the value has not been checked against the instrument cluster or another source on a car yet. */
    val checkedOnCar: Boolean = true,
    /** The lines of the chart; [points] is all of them together in time order. */
    val lines: List<ChartLine> = listOf(ChartLine("", points))
) {
    // Worked out once: the screen reads them on every redraw (a touch moves the cursor in all charts).
    val min: Double by lazy { points.minOfOrNull { it.value } ?: Double.NaN }
    val max: Double by lazy { points.maxOfOrNull { it.value } ?: Double.NaN }

    /** Plain mean of the point values. */
    val average: Double by lazy { if (points.isEmpty()) Double.NaN else points.sumOf { it.value } / points.size }

    // Per line: lines are read at their own times, so the gaps of the merged points say nothing about one line.
    private val lineHolds: List<Long> by lazy { lines.map { holdOf(it) } }

    /**
     * A reading older than this is not shown for a later time: it may have changed since. With several lines the
     * longest of their limits.
     */
    val holdMs: Long by lazy { lineHolds.maxOrNull() ?: minHoldMs }

    /**
     * The value shown for a touched time: that of the last point at or before [elapsedMs]; null before the first
     * point, and null when that point is older than the staleness limit. Of the first line, see [valueAt] with a
     * line for the others.
     */
    fun valueAt(elapsedMs: Long): Double? = lines.firstOrNull()?.let { valueAt(it, elapsedMs) }

    /** Like [valueAt] for one [line] of this chart, with the staleness limit of that line alone. */
    fun valueAt(line: ChartLine, elapsedMs: Long): Double? {
        val index = line.points.binarySearch { it.elapsedMs.compareTo(elapsedMs) }
        val last = if (index >= 0) index else -index - 2 // insertion point - 1
        val point = line.points.getOrNull(last) ?: return null
        return point.value.takeIf { elapsedMs - point.elapsedMs <= holdMsOf(line) }
    }

    /** The staleness limit of one [line] of this chart. */
    fun holdMsOf(line: ChartLine): Long =
        lines.indexOfFirst { it === line }.let { if (it >= 0) lineHolds[it] else holdOf(line) }

    /**
     * The points of every line split where no value of that line was known: between two neighbours of a line
     * further apart than its limit the line must not be drawn. For one line they concatenated give [points]; empty
     * for no points.
     */
    fun segments(): List<List<ChartPoint>> = lines.flatMap { segmentsOf(it) }

    /** The points of one [line] split like [segments]. */
    fun segmentsOf(line: ChartLine): List<List<ChartPoint>> {
        val hold = holdMsOf(line)
        val pts = line.points
        val result = mutableListOf<List<ChartPoint>>()
        var from = 0
        for (i in 1 until pts.size) {
            if (pts[i].elapsedMs - pts[i - 1].elapsedMs > hold) {
                result += pts.subList(from, i)
                from = i
            }
        }
        if (pts.isNotEmpty()) result += pts.subList(from, pts.size)
        return result
    }

    private fun holdOf(line: ChartLine): Long {
        val gaps = line.points.zipWithNext { a, b -> b.elapsedMs - a.elapsedMs }.sorted()
        return maxOf(minHoldMs, if (gaps.isEmpty()) 0L else gaps[gaps.size / 2] * STALE_GAP_FACTOR)
    }

    /** [segments], each reduced like [downsample] to at most [maxPoints] points. */
    fun downsampledSegments(maxPoints: Int): List<List<ChartPoint>> = segments().map { reduce(it, maxPoints) }

    /** [segmentsOf] one [line], each reduced like [downsample]. */
    fun downsampledSegments(line: ChartLine, maxPoints: Int): List<List<ChartPoint>> =
        segmentsOf(line).map { reduce(it, maxPoints) }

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

/** The signal of the boost chart, which is made from two PIDs and has no PID of its own. */
const val BOOST_SIGNAL = "boost"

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
        else DriveChart(
            signal, decoder.title, decoder.unit, decoder.stepped, points, decoder.minHoldMs, decoder.checkedOnCar
        ) to decoder.order
    }.toMutableList()
    // First, so that on the same order value (intake pressure) the boost chart comes before it.
    boostChart(samples, start)?.let { charts.add(0, it to BOOST_ORDER) }
    // After the oil temperature, the pressures first and then the temperatures.
    tirePressureChart(samples, start)?.let { charts += it to BMW_ORDER_BASE + BmwValue.TIRE_FRONT_LEFT.ordinal }
    tireTempChart(samples, start)?.let { charts += it to BMW_ORDER_BASE + BmwValue.TIRE_TEMP_FRONT_LEFT.ordinal }
    return DriveCharts(
        durationMs = samples.last().timeMs - start,
        charts = charts.sortedBy { it.second }.map { it.first }
    )
}

/**
 * Boost like the dashboard shows it: the manifold pressure minus the barometric pressure, which is only read once
 * in a while, so each manifold reading uses the latest barometric one before it (none yet: no point).
 */
private fun boostChart(samples: List<DriveSample>, start: Long): DriveChart? {
    val manifold = samples.filter { it.signal == ObdCommand.MANIFOLD_PRESSURE.code }
    val barometric = samples.filter { it.signal == ObdCommand.BAROMETRIC_PRESSURE.code }
    if (manifold.isEmpty() || barometric.isEmpty()) return null

    val points = mutableListOf<ChartPoint>()
    var latestBarometricKpa: Double? = null
    var next = 0
    for (sample in manifold) {
        while (next < barometric.size && barometric[next].timeMs <= sample.timeMs) {
            standardValue(barometric[next].signal, barometric[next].data)?.let { latestBarometricKpa = it }
            next++
        }
        val baro = latestBarometricKpa ?: continue
        val map = standardValue(sample.signal, sample.data) ?: continue
        points += ChartPoint(sample.timeMs - start, (map - baro) / KPA_PER_BAR)
    }
    return if (points.isEmpty()) null else DriveChart(BOOST_SIGNAL, "Boost", "bar", stepped = false, points = points)
}

/** The pressures of the four tires as one chart with a line per wheel; null if no wheel has a pressure. */
private fun tirePressureChart(samples: List<DriveSample>, start: Long): DriveChart? =
    tireChart(samples, start, TIRE_PRESSURE_SIGNAL, "Tire pressure", "bar", TIRE_PRESSURE_WHEELS)

/** The temperatures of the four tires as one chart with a line per wheel; null if no wheel has a temperature. */
private fun tireTempChart(samples: List<DriveSample>, start: Long): DriveChart? =
    tireChart(samples, start, TIRE_TEMP_SIGNAL, "Tire temp", "°C", TIRE_TEMP_WHEELS)

/**
 * One chart with a line per wheel of [wheels] (label and value, in the order of the lines); a wheel without a
 * decodable point has no line, and without any line there is no chart. A tire's pressure and temperature are in
 * the answer of one DID, so both charts read the same samples.
 */
private fun tireChart(
    samples: List<DriveSample>,
    start: Long,
    chartSignal: String,
    title: String,
    unit: String,
    wheels: List<Pair<String, BmwValue>>
): DriveChart? {
    val lines = wheels.mapNotNull { (label, value) ->
        val signal = "${value.ecu}:22${value.did}"
        val points = samples.mapNotNull { sample ->
            if (sample.signal != signal) null
            else value.decode(sample.data)?.let { ChartPoint(sample.timeMs - start, it) }
        }
        if (points.isEmpty()) null else ChartLine(label, points)
    }
    if (lines.isEmpty()) return null
    return DriveChart(
        signal = chartSignal,
        title = title,
        unit = unit,
        stepped = true,
        points = lines.flatMap { it.points }.sortedBy { it.elapsedMs }, // stable: lines keep their order on a tie
        minHoldMs = TIRE_MIN_HOLD_MS,
        lines = lines
    )
}

private val TIRE_PRESSURE_WHEELS = listOf(
    "FL" to BmwValue.TIRE_FRONT_LEFT,
    "FR" to BmwValue.TIRE_FRONT_RIGHT,
    "RL" to BmwValue.TIRE_REAR_LEFT,
    "RR" to BmwValue.TIRE_REAR_RIGHT
)

private val TIRE_TEMP_WHEELS = listOf(
    "FL" to BmwValue.TIRE_TEMP_FRONT_LEFT,
    "FR" to BmwValue.TIRE_TEMP_FRONT_RIGHT,
    "RL" to BmwValue.TIRE_TEMP_REAR_LEFT,
    "RR" to BmwValue.TIRE_TEMP_REAR_RIGHT
)

private const val KPA_PER_BAR = 100.0
private val BOOST_ORDER = ObdCommand.DASHBOARD.indexOf(ObdCommand.MANIFOLD_PRESSURE)

private class Decoder(
    val title: String,
    val unit: String,
    val stepped: Boolean,
    val order: Int,
    val minHoldMs: Long = DEFAULT_MIN_HOLD_MS,
    val checkedOnCar: Boolean = true,
    val decode: (List<Int>) -> Double?
) {
    fun decode(data: List<Int>): Double? = decode.invoke(data)?.takeIf { it.isFinite() }
}

/** How a standard PID is shown: like its dashboard gauge, as `DriveChartLabelsTest` checks. */
private class Label(
    val title: String,
    val unit: String,
    val checkedOnCar: Boolean = true,
    /** The parsed value is divided by this to get [unit]. */
    val divisor: Double = 1.0
)

private val LABELS: Map<ObdCommand, Label> = mapOf(
    ObdCommand.ENGINE_RPM to Label("Engine speed", "rpm"),
    ObdCommand.VEHICLE_SPEED to Label("Speed", "km/h"),
    ObdCommand.COOLANT_TEMP to Label("Coolant", "°C"),
    ObdCommand.MANIFOLD_PRESSURE to Label("Intake pressure", "kPa"),
    ObdCommand.BATTERY_VOLTAGE to Label("Battery", "V"),
    ObdCommand.ENGINE_LOAD to Label("Load", "%"),
    ObdCommand.FUEL_RAIL_PRESSURE to Label("Fuel rail", "bar", divisor = KPA_PER_BAR),
    ObdCommand.ACTUAL_TORQUE to Label("Torque", "%"),
    ObdCommand.REFERENCE_TORQUE to Label("Reference torque", "Nm"),
    ObdCommand.INTAKE_AIR_TEMP to Label("Intake air", "°C"),
    ObdCommand.AMBIENT_AIR_TEMP to Label("Outside", "°C"),
    ObdCommand.THROTTLE_POSITION to Label("Throttle", "%"),
    ObdCommand.ACCELERATOR_PEDAL to Label("Pedal", "%", checkedOnCar = false),
    ObdCommand.TIMING_ADVANCE to Label("Timing", "°", checkedOnCar = false),
    ObdCommand.FUEL_LEVEL to Label("Fuel", "%", checkedOnCar = false),
    ObdCommand.CATALYST_TEMP to Label("Catalyst", "°C", checkedOnCar = false),
    ObdCommand.SHORT_TERM_FUEL_TRIM to Label("Fuel trim (short)", "%", checkedOnCar = false),
    ObdCommand.LONG_TERM_FUEL_TRIM to Label("Fuel trim (long)", "%", checkedOnCar = false),
    ObdCommand.COMMANDED_LAMBDA to Label("Lambda", "λ", checkedOnCar = false),
    ObdCommand.ABSOLUTE_LOAD to Label("Absolute load", "%", checkedOnCar = false),
    ObdCommand.RUN_TIME to Label("Run time", "min", checkedOnCar = false, divisor = 60.0),
    ObdCommand.ODOMETER to Label("Odometer", "km"), // 01A6 matches the cluster (2026-12-25)
    ObdCommand.FUEL_RATE to Label("Fuel rate", "g/s", checkedOnCar = false),
    ObdCommand.ENGINE_FRICTION_TORQUE to Label("Engine friction", "%", checkedOnCar = false),
    ObdCommand.CATALYST_TEMP_DOWNSTREAM to Label("Catalyst (downstream)", "°C", checkedOnCar = false)
    // No entry for 0167/0168: two values per answer, no chart yet.
    // No entry for the barometric pressure: it only feeds the boost chart.
)

private const val BMW_ORDER_BASE = 100_000
private const val SLOW_EVERY_NTH_CYCLE = 10

private fun decoderFor(signal: String): Decoder? {
    ObdCommand.entries.firstOrNull { it.code == signal }?.let { command ->
        val label = LABELS[command] ?: return null
        val index = ObdCommand.DASHBOARD.indexOf(command)
        return Decoder(
            title = label.title,
            unit = label.unit,
            stepped = command.everyNthCycle >= SLOW_EVERY_NTH_CYCLE,
            order = if (index >= 0) index else ObdCommand.DASHBOARD.size + command.ordinal,
            checkedOnCar = label.checkedOnCar
        ) { data -> standardValue(signal, data)?.let { it / label.divisor } }
    }
    // The tires are not here: their DIDs make the charts of tireChart, one per quantity and not one per wheel.
    val oil = BmwValue.OIL_TEMP
    if (signal != "${oil.ecu}:22${oil.did}") return null
    return Decoder(
        title = "Oil temp",
        unit = "°C",
        stepped = true,
        order = BMW_ORDER_BASE + oil.ordinal,
        minHoldMs = OIL_MIN_HOLD_MS,
        checkedOnCar = false,
        decode = oil::decode
    )
}

/** The decoded value of a standard PID, or null if it cannot be decoded. */
private fun standardValue(signal: String, data: List<Int>): Double? {
    val response = "41 ${signal.substring(2)} " + data.joinToString(" ") { String.format(Locale.US, "%02X", it) }
    return (ObdProtocolParser.parseStandard(signal, response) as? ObdParseResult.Reading)?.reading?.value
}
