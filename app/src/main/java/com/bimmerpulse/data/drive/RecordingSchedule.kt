package com.bimmerpulse.data.drive

import com.bimmerpulse.data.polling.PollSchedule
import com.bimmerpulse.domain.model.ObdCommand

private val EVERY_CYCLE = listOf(
    ObdCommand.ENGINE_RPM, ObdCommand.VEHICLE_SPEED, ObdCommand.MANIFOLD_PRESSURE, ObdCommand.THROTTLE_POSITION
)

/** Every second cycle. The fuel rate is for the fuel used by a drive (km/L, to be checked against the cluster). */
private val EVERY_SECOND = listOf(ObdCommand.ENGINE_LOAD, ObdCommand.ACTUAL_TORQUE, ObdCommand.FUEL_RATE)

private val SLOW = listOf(
    ObdCommand.BAROMETRIC_PRESSURE, ObdCommand.COOLANT_TEMP, ObdCommand.INTAKE_AIR_TEMP,
    ObdCommand.AMBIENT_AIR_TEMP, ObdCommand.BATTERY_VOLTAGE, ObdCommand.ODOMETER
)

/** What a recorded drive always contains, whatever gauges are shown. */
val RECORDING_SCHEDULE: PollSchedule = PollSchedule(
    commands = EVERY_CYCLE + EVERY_SECOND + SLOW,
    everyNthCycle = EVERY_CYCLE.associateWith { 1 } + EVERY_SECOND.associateWith { 2 } + SLOW.associateWith { 10 }
)
