package com.bimmerpulse.data.drive

import com.bimmerpulse.data.parser.ObdProtocolParser
import com.bimmerpulse.domain.model.ObdCommand
import com.bimmerpulse.domain.model.ObdParseResult

/**
 * How far the car went during a drive: its last odometer value minus the first, in km. Null with fewer than two
 * odometer values. [samples] in time order; other signals are ignored.
 */
fun drivenKm(samples: List<DriveSample>): Double? {
    val values = samples.filter { it.signal == ObdCommand.ODOMETER.code }.mapNotNull(::odometerKm)
    return if (values.size < 2) null else values.last() - values.first()
}

private fun odometerKm(sample: DriveSample): Double? {
    val response = "41 A6 " + sample.data.joinToString(" ") { "%02X".format(it) }
    return (ObdProtocolParser.parseStandard(sample.signal, response) as? ObdParseResult.Reading)?.reading?.value
}
