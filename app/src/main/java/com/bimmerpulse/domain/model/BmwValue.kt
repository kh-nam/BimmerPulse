package com.bimmerpulse.domain.model

/** A value read from a BMW ECU with UDS service 22 that the dashboard can show as a gauge. */
enum class BmwValue(val ecu: String, val did: String) {
    OIL_TEMP("18", "DA25"),
    TIRE_FRONT_LEFT("29", "DC98"),
    TIRE_FRONT_RIGHT("29", "DC99"),
    TIRE_REAR_LEFT("29", "DC9A"),
    TIRE_REAR_RIGHT("29", "DC9B"),

    // The temperature of a tire is in the same answer as its pressure.
    TIRE_TEMP_FRONT_LEFT("29", "DC98"),
    TIRE_TEMP_FRONT_RIGHT("29", "DC99"),
    TIRE_TEMP_REAR_LEFT("29", "DC9A"),
    TIRE_TEMP_REAR_RIGHT("29", "DC9B");

    /**
     * Converts the bytes after "62 <DID>"; null if there are too few. OBDb formulas: a tyre is bytes 5-6 in
     * millibar (checked against the instrument cluster); the oil value is a signed 16-bit number minus 48
     * (not checked on a car yet). A tire temperature is byte 7 in °F, shown in °C (not verified: in the log
     * of 2026-12-25 the bytes of the four tires were 66/68/68/66 while the cluster showed 18/18/16/16 °C).
     */
    fun decode(data: List<Int>): Double? = when (this) {
        OIL_TEMP -> if (data.size < 2) null else (((data[0] shl 8) or data[1]).toShort().toInt() - OIL_OFFSET).toDouble()
        TIRE_TEMP_FRONT_LEFT, TIRE_TEMP_FRONT_RIGHT, TIRE_TEMP_REAR_LEFT, TIRE_TEMP_REAR_RIGHT ->
            if (data.size <= TIRE_TEMP_BYTE) null else (data[TIRE_TEMP_BYTE] - FAHRENHEIT_FREEZING) * 5.0 / 9.0
        else -> if (data.size < TIRE_BYTES) null else ((data[5] shl 8) or data[6]) / MILLIBAR_PER_BAR
    }

    private companion object {
        const val OIL_OFFSET = 48
        const val TIRE_BYTES = 7
        const val TIRE_TEMP_BYTE = 7
        const val FAHRENHEIT_FREEZING = 32
        const val MILLIBAR_PER_BAR = 1000.0
    }
}
