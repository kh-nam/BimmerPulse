package com.bimmerpulse.domain.model

/**
 * Standard Mode 01 queries. Every code is on the read-only whitelist.
 *
 * Each query costs ~180 ms on the adapter of the field logs, so [CORE] (what the app polls today) is kept small.
 * [EXTENDED] sensors were seen answering on the test car (7E8) but are only polled when a screen asks for
 * them: pass the wanted list to `VehicleRepositoryImpl(commands = { ... })`. Slow-changing values use
 * [everyNthCycle] so they do not slow every cycle down.
 */
enum class ObdCommand(val code: String, val everyNthCycle: Int = 1) {
    ENGINE_RPM("010C"),
    VEHICLE_SPEED("010D"),
    COOLANT_TEMP("0105"),
    BATTERY_VOLTAGE("0142"),

    // ---- Extended ----
    ENGINE_LOAD("0104"),
    MANIFOLD_PRESSURE("010B"),

    /** Changes with weather/altitude only; needed once in a while for the boost calculation. */
    BAROMETRIC_PRESSURE("0133", everyNthCycle = 30),
    FUEL_RAIL_PRESSURE("0123"),
    ACTUAL_TORQUE("0162"),

    /** A constant of the engine. */
    REFERENCE_TORQUE("0163", everyNthCycle = 60);

    companion object {
        /** The four sensors polled by default. */
        val CORE: List<ObdCommand> = listOf(ENGINE_RPM, VEHICLE_SPEED, COOLANT_TEMP, BATTERY_VOLTAGE)

        /** Everything else; boost needs [MANIFOLD_PRESSURE] + [BAROMETRIC_PRESSURE], torque in Nm needs both torques. */
        val EXTENDED: List<ObdCommand> = entries - CORE.toSet()

        /**
         * Every PID the dashboard can poll, in polling order (fast sensors first). The actual list is the subset its
         * layout needs (`DashboardLayout.pollCommands`). Torque is left out until the reference torque (648 Nm on
         * the test car, above the B58 rating) is checked against a log under load.
         */
        val DASHBOARD: List<ObdCommand> = listOf(
            ENGINE_RPM, VEHICLE_SPEED, MANIFOLD_PRESSURE, ENGINE_LOAD,
            FUEL_RAIL_PRESSURE, COOLANT_TEMP, BATTERY_VOLTAGE, BAROMETRIC_PRESSURE
        )

        /**
         * Dashboard schedule: RPM, speed and boost every cycle; the rest less often. On the field-log adapter
         * (~180 ms per query) that is ~4.2 queries, ~0.75 s per cycle on average, instead of ~1.4 s for all 8.
         * Cycle 0 asks everything, so every gauge gets a value right away.
         */
        val DASHBOARD_EVERY_NTH_CYCLE: Map<ObdCommand, Int> = mapOf(
            ENGINE_LOAD to 2,
            FUEL_RAIL_PRESSURE to 3,
            COOLANT_TEMP to 5,
            BATTERY_VOLTAGE to 10
        )
    }
}
