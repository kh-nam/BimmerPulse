package com.bimmerpulse.domain.model

/**
 * Standard Mode 01 queries. Every code is on the read-only whitelist.
 *
 * Each query costs ~180 ms on the adapter of the field logs, so [CORE] (what the app polls today) is kept small.
 * [EXTENDED] sensors were seen answering on the test car (7E8) but are only polled when a screen asks for
 * them: pass the wanted list to `VehicleRepositoryImpl(commands = ...)`. Slow-changing values use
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
    }
}
