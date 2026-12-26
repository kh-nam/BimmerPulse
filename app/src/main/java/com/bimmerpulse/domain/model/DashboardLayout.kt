package com.bimmerpulse.domain.model

enum class GaugeStyle { ARC, TILE }

/** A gauge the dashboard can show, with the standard PIDs it needs. */
enum class GaugeId(
    val commands: List<ObdCommand>,
    val defaultStyle: GaugeStyle,
    /** The BMW value this gauge shows, null for gauges of standard PIDs. */
    val bmwValue: BmwValue? = null
) {
    RPM(listOf(ObdCommand.ENGINE_RPM), GaugeStyle.ARC),
    SPEED(listOf(ObdCommand.VEHICLE_SPEED), GaugeStyle.ARC),
    BOOST(listOf(ObdCommand.MANIFOLD_PRESSURE, ObdCommand.BAROMETRIC_PRESSURE), GaugeStyle.ARC),
    COOLANT(listOf(ObdCommand.COOLANT_TEMP), GaugeStyle.ARC),
    LOAD(listOf(ObdCommand.ENGINE_LOAD), GaugeStyle.TILE),
    FUEL_RAIL(listOf(ObdCommand.FUEL_RAIL_PRESSURE), GaugeStyle.TILE),
    BATTERY(listOf(ObdCommand.BATTERY_VOLTAGE), GaugeStyle.TILE),
    MANIFOLD(listOf(ObdCommand.MANIFOLD_PRESSURE), GaugeStyle.TILE),
    THROTTLE(listOf(ObdCommand.THROTTLE_POSITION), GaugeStyle.TILE),
    PEDAL(listOf(ObdCommand.ACCELERATOR_PEDAL), GaugeStyle.TILE),
    TIMING(listOf(ObdCommand.TIMING_ADVANCE), GaugeStyle.TILE),
    ABSOLUTE_LOAD(listOf(ObdCommand.ABSOLUTE_LOAD), GaugeStyle.TILE),
    TORQUE(listOf(ObdCommand.ACTUAL_TORQUE), GaugeStyle.TILE),
    LAMBDA(listOf(ObdCommand.COMMANDED_LAMBDA), GaugeStyle.TILE),
    SHORT_FUEL_TRIM(listOf(ObdCommand.SHORT_TERM_FUEL_TRIM), GaugeStyle.TILE),
    LONG_FUEL_TRIM(listOf(ObdCommand.LONG_TERM_FUEL_TRIM), GaugeStyle.TILE),
    INTAKE_AIR(listOf(ObdCommand.INTAKE_AIR_TEMP), GaugeStyle.TILE),
    CATALYST(listOf(ObdCommand.CATALYST_TEMP), GaugeStyle.TILE),
    AMBIENT(listOf(ObdCommand.AMBIENT_AIR_TEMP), GaugeStyle.TILE),
    FUEL_LEVEL(listOf(ObdCommand.FUEL_LEVEL), GaugeStyle.TILE),
    RUN_TIME(listOf(ObdCommand.RUN_TIME), GaugeStyle.TILE),
    OIL_TEMP(emptyList(), GaugeStyle.TILE, BmwValue.OIL_TEMP),
    TIRE_FL(emptyList(), GaugeStyle.TILE, BmwValue.TIRE_FRONT_LEFT),
    TIRE_FR(emptyList(), GaugeStyle.TILE, BmwValue.TIRE_FRONT_RIGHT),
    TIRE_RL(emptyList(), GaugeStyle.TILE, BmwValue.TIRE_REAR_LEFT),
    TIRE_RR(emptyList(), GaugeStyle.TILE, BmwValue.TIRE_REAR_RIGHT),
    ODOMETER(listOf(ObdCommand.ODOMETER), GaugeStyle.TILE),
    TIRE_TEMP_FL(emptyList(), GaugeStyle.TILE, BmwValue.TIRE_TEMP_FRONT_LEFT),
    TIRE_TEMP_FR(emptyList(), GaugeStyle.TILE, BmwValue.TIRE_TEMP_FRONT_RIGHT),
    TIRE_TEMP_RL(emptyList(), GaugeStyle.TILE, BmwValue.TIRE_TEMP_REAR_LEFT),
    TIRE_TEMP_RR(emptyList(), GaugeStyle.TILE, BmwValue.TIRE_TEMP_REAR_RIGHT),

    FUEL_RATE(listOf(ObdCommand.FUEL_RATE), GaugeStyle.TILE),
    ENGINE_FRICTION(listOf(ObdCommand.ENGINE_FRICTION_TORQUE), GaugeStyle.TILE),
    COOLANT_1(listOf(ObdCommand.COOLANT_TEMP_SENSORS), GaugeStyle.TILE),
    COOLANT_2(listOf(ObdCommand.COOLANT_TEMP_SENSORS), GaugeStyle.TILE),
    INTAKE_1(listOf(ObdCommand.INTAKE_TEMP_SENSORS), GaugeStyle.TILE),
    INTAKE_2(listOf(ObdCommand.INTAKE_TEMP_SENSORS), GaugeStyle.TILE),
    CATALYST_DOWNSTREAM(listOf(ObdCommand.CATALYST_TEMP_DOWNSTREAM), GaugeStyle.TILE),

    /** The four tires at once, laid out like the car's own tire screen. */
    TIRES(emptyList(), GaugeStyle.ARC);

    /** Every BMW value this gauge shows: [bmwValue] for a one-value gauge, all eight tire values for [TIRES]. */
    val bmwValues: List<BmwValue>
        get() = if (this == TIRES) TIRE_VALUES else listOfNotNull(bmwValue)

    /**
     * The styles this gauge can be shown in: [TIRES] has eight values and needs the room of a gauge, so it is
     * a gauge only (it draws no arc, but a gauge is the size it takes on the dashboard).
     */
    val allowedStyles: Set<GaugeStyle>
        get() = if (this == TIRES) setOf(GaugeStyle.ARC) else GaugeStyle.entries.toSet()
}

private val TIRE_VALUES = listOf(
    BmwValue.TIRE_FRONT_LEFT, BmwValue.TIRE_FRONT_RIGHT, BmwValue.TIRE_REAR_LEFT, BmwValue.TIRE_REAR_RIGHT,
    BmwValue.TIRE_TEMP_FRONT_LEFT, BmwValue.TIRE_TEMP_FRONT_RIGHT, BmwValue.TIRE_TEMP_REAR_LEFT, BmwValue.TIRE_TEMP_REAR_RIGHT
)

data class GaugeItem(val id: GaugeId, val style: GaugeStyle = id.defaultStyle)

/**
 * The gauges on the dashboard, in display order. Each gauge appears at most once.
 * Edits return a new layout; the stored form is [encode] / [decode].
 */
data class DashboardLayout(val items: List<GaugeItem>) {
    init {
        require(items.map { it.id }.toSet().size == items.size) { "A gauge can appear only once: $items" }
    }

    val ids: List<GaugeId> get() = items.map { it.id }

    /** Gauges that can still be added, in their natural order. */
    val hidden: List<GaugeId> get() = GaugeId.entries - ids.toSet()

    fun add(id: GaugeId): DashboardLayout = if (id in ids) this else copy(items = items + GaugeItem(id))

    fun remove(id: GaugeId): DashboardLayout = copy(items = items.filterNot { it.id == id })

    /** Moves [id] to the position [target] currently has. Unknown ids leave the layout unchanged. */
    fun move(id: GaugeId, target: GaugeId): DashboardLayout {
        val from = ids.indexOf(id)
        val to = ids.indexOf(target)
        if (from < 0 || to < 0 || from == to) return this
        return copy(items = items.toMutableList().apply { add(to, removeAt(from)) })
    }

    /** Moves [id] one place towards the start ([delta] -1) or the end (+1); stops at the ends. */
    fun shift(id: GaugeId, delta: Int): DashboardLayout {
        val from = ids.indexOf(id)
        if (from < 0) return this
        val to = (from + delta).coerceIn(0, items.lastIndex)
        return move(id, ids[to])
    }

    /** A style the gauge cannot have ([GaugeId.allowedStyles]) leaves it as it is. */
    fun withStyle(id: GaugeId, style: GaugeStyle): DashboardLayout =
        copy(items = items.map { if (it.id == id && style in id.allowedStyles) it.copy(style = style) else it })

    /**
     * What to poll for this layout: the PIDs of the shown gauges plus [ALERT_COMMANDS], in the order of
     * [ObdCommand.DASHBOARD] (fast sensors first).
     */
    fun pollCommands(): List<ObdCommand> {
        val needed = items.flatMap { it.id.commands }.toSet() + ALERT_COMMANDS
        return ObdCommand.DASHBOARD.filter { it in needed }
    }

    /** The BMW values the gauges show. */
    fun bmwValues(): Set<BmwValue> = items.flatMapTo(linkedSetOf()) { it.id.bmwValues }

    /** Average adapter queries per polling cycle, given [ObdCommand.DASHBOARD_EVERY_NTH_CYCLE]. */
    fun averageQueriesPerCycle(): Double = pollCommands().sumOf { command ->
        1.0 / (ObdCommand.DASHBOARD_EVERY_NTH_CYCLE[command] ?: command.everyNthCycle).coerceAtLeast(1)
    }

    /** Estimated time between two readings of an every-cycle sensor such as RPM. */
    fun estimatedCycleMs(): Long = Math.round(averageQueriesPerCycle() * ESTIMATED_QUERY_MS)

    /** e.g. "RPM:ARC,SPEED:ARC,LOAD:TILE"; an empty layout is "". */
    fun encode(): String = items.joinToString(",") { "${it.id.name}:${it.style.name}" }

    companion object {
        /**
         * Polled even without their gauge, so the coolant and battery alerts keep working. They are slow
         * PIDs (every 5th / 10th cycle), so this costs ~0.3 queries per cycle.
         */
        val ALERT_COMMANDS: Set<ObdCommand> = setOf(ObdCommand.COOLANT_TEMP, ObdCommand.BATTERY_VOLTAGE)

        /** Per query on the field-log adapter (ELM327 clone, physical addressing 7E0). */
        const val ESTIMATED_QUERY_MS = 180L

        val DEFAULT = DashboardLayout(
            listOf(GaugeId.RPM, GaugeId.SPEED, GaugeId.BOOST, GaugeId.COOLANT, GaugeId.LOAD, GaugeId.FUEL_RAIL, GaugeId.BATTERY)
                .map { GaugeItem(it) }
        )

        /**
         * Reads [encode]d text. Null (never saved) gives [DEFAULT]; "" is a layout the user emptied.
         * Unknown ids (e.g. from a newer app version) and repeated ids are skipped; an unknown style, or one the
         * gauge cannot have, falls back to the gauge's default style.
         */
        fun decode(text: String?): DashboardLayout {
            if (text == null) return DEFAULT
            val items = text.split(',')
                .mapNotNull { entry ->
                    val parts = entry.trim().split(':')
                    val id = GaugeId.entries.firstOrNull { it.name == parts[0] } ?: return@mapNotNull null
                    val style = id.allowedStyles.firstOrNull { it.name == parts.getOrNull(1) } ?: id.defaultStyle
                    GaugeItem(id, style)
                }
                .distinctBy { it.id }
            return DashboardLayout(items)
        }
    }
}
