package com.bimmerpulse.domain.model

/** Standard Mode 01 queries polled every cycle. Every code is on the read-only whitelist. */
enum class ObdCommand(val code: String) {
    ENGINE_RPM("010C"),
    VEHICLE_SPEED("010D"),
    COOLANT_TEMP("0105"),
    BATTERY_VOLTAGE("0142")
}
