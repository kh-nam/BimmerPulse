package com.bimmerpulse.domain.model

/**
 * Standard Mode 01 queries. Every code is on the read-only whitelist.
 *
 * Each query costs ~180 ms on the adapter of the field logs, so [CORE] (what the app polls today) is kept small.
 * [EXTENDED] sensors are listed in the supported-PID bitmaps of the test car (7E8) but are only polled when a
 * screen asks for them: pass the wanted list to `VehicleRepositoryImpl(commands = { ... })`. Slow-changing values
 * use [everyNthCycle] so they do not slow every cycle down.
 *
 * [ODOMETER] is read for drive records and for the odometer gauge.
 *
 * 0167/0168 (two sensors with a presence byte) give two readings each. Deliberately absent: PIDs whose meaning on
 * this car is unclear (7A, ...).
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
    REFERENCE_TORQUE("0163", everyNthCycle = 60),

    /** 49 °C in the field log. */
    INTAKE_AIR_TEMP("010F"),

    /** 23 °C in the field log; changes with the weather only. */
    AMBIENT_AIR_TEMP("0146", everyNthCycle = 30),

    /** Absolute throttle position; 13.7 % at idle in the field log. */
    THROTTLE_POSITION("0111"),

    /** Accelerator pedal position D (the driver's foot, not the throttle plate). */
    ACCELERATOR_PEDAL("0149"),
    TIMING_ADVANCE("010E"),
    FUEL_LEVEL("012F", everyNthCycle = 30),

    /** Catalyst temperature, bank 1 sensor 1. */
    CATALYST_TEMP("013C"),

    /** Bank 1. */
    SHORT_TERM_FUEL_TRIM("0106"),

    /** Bank 1; the ECU's learned correction, changes over minutes. */
    LONG_TERM_FUEL_TRIM("0107", everyNthCycle = 30),

    /** Commanded air-fuel equivalence ratio (lambda). */
    COMMANDED_LAMBDA("0144"),
    ABSOLUTE_LOAD("0143"),

    /** Seconds since the engine started. */
    RUN_TIME("011F", everyNthCycle = 10),

    /** Total distance of the car, for the distance of a recorded drive. */
    ODOMETER("01A6", everyNthCycle = 10),

    /** Engine fuel rate in 0.02 g/s (two values, engine and vehicle; the engine one is used). Not checked on a car. */
    FUEL_RATE("019D"),

    /** Engine friction as % of the reference torque, A - 125. Not checked on a car. */
    ENGINE_FRICTION_TORQUE("018E"),

    /** Two coolant temperature sensors: presence byte, then sensor 1 and 2 (value - 40 °C). */
    COOLANT_TEMP_SENSORS("0167"),

    /** Intake air temperature sensors of bank 1: presence byte, then sensor 1 and 2 (value - 40 °C). */
    INTAKE_TEMP_SENSORS("0168"),

    /** Catalyst temperature, bank 1 sensor 2 (behind the catalyst). Not answered in any log yet. */
    CATALYST_TEMP_DOWNSTREAM("013E");

    companion object {
        /** The four sensors polled by default. */
        val CORE: List<ObdCommand> = listOf(ENGINE_RPM, VEHICLE_SPEED, COOLANT_TEMP, BATTERY_VOLTAGE)

        /** Everything else; boost needs [MANIFOLD_PRESSURE] + [BAROMETRIC_PRESSURE], torque in Nm needs both torques. */
        val EXTENDED: List<ObdCommand> = entries - CORE.toSet()

        /**
         * Every PID the dashboard can poll, in polling order (fast sensors first). The actual list is the subset its
         * layout needs (`DashboardLayout.pollCommands`). Torque is polled as a percentage only: the reference
         * torque (648 Nm on the test car, above the B58 rating) is left out until it is checked against a log
         * under load.
         */
        val DASHBOARD: List<ObdCommand> = listOf(
            ENGINE_RPM, VEHICLE_SPEED, MANIFOLD_PRESSURE, THROTTLE_POSITION, ACCELERATOR_PEDAL, TIMING_ADVANCE,
            ENGINE_LOAD, ABSOLUTE_LOAD, ACTUAL_TORQUE, COMMANDED_LAMBDA, SHORT_TERM_FUEL_TRIM,
            FUEL_RAIL_PRESSURE, INTAKE_AIR_TEMP, CATALYST_TEMP, COOLANT_TEMP, BATTERY_VOLTAGE, RUN_TIME,
            LONG_TERM_FUEL_TRIM, FUEL_LEVEL, AMBIENT_AIR_TEMP, BAROMETRIC_PRESSURE, ODOMETER,
            FUEL_RATE, ENGINE_FRICTION_TORQUE, COOLANT_TEMP_SENSORS, INTAKE_TEMP_SENSORS, CATALYST_TEMP_DOWNSTREAM
        )

        /**
         * Dashboard schedule: driver inputs (RPM, speed, boost, throttle, pedal, timing) every cycle; the rest less
         * often, on top of the slow defaults of the enum. For the default layout on the field-log adapter (~180 ms
         * per query) that is ~4.2 queries, ~0.75 s per cycle on average, instead of ~1.4 s for all 8.
         * Cycle 0 asks everything, so every gauge gets a value right away.
         */
        val DASHBOARD_EVERY_NTH_CYCLE: Map<ObdCommand, Int> = mapOf(
            ENGINE_LOAD to 2,
            ABSOLUTE_LOAD to 2,
            ACTUAL_TORQUE to 2,
            COMMANDED_LAMBDA to 2,
            SHORT_TERM_FUEL_TRIM to 2,
            FUEL_RAIL_PRESSURE to 3,
            INTAKE_AIR_TEMP to 5,
            CATALYST_TEMP to 5,
            COOLANT_TEMP to 5,
            BATTERY_VOLTAGE to 10,
            FUEL_RATE to 2,
            ENGINE_FRICTION_TORQUE to 2,
            COOLANT_TEMP_SENSORS to 5,
            INTAKE_TEMP_SENSORS to 5,
            CATALYST_TEMP_DOWNSTREAM to 5
        )
    }
}
