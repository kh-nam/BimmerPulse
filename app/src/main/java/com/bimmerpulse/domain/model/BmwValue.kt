package com.bimmerpulse.domain.model

/** A value read from a BMW ECU with UDS service 22 that the dashboard can show as a gauge. */
enum class BmwValue(val ecu: String, val did: String) {
    OIL_TEMP("18", "DA25"),

    // Which DID is which wheel was checked against photos of the car's tire screen (2026-12-25 and 2026-12-26).
    TIRE_FRONT_LEFT("29", "DC99"),
    TIRE_FRONT_RIGHT("29", "DC9A"),
    TIRE_REAR_LEFT("29", "DC9B"),
    TIRE_REAR_RIGHT("29", "DC98"),

    // The temperature of a tire is in the same answer as its pressure.
    TIRE_TEMP_FRONT_LEFT("29", "DC99"),
    TIRE_TEMP_FRONT_RIGHT("29", "DC9A"),
    TIRE_TEMP_REAR_LEFT("29", "DC9B"),
    TIRE_TEMP_REAR_RIGHT("29", "DC98");

    /**
     * Converts the bytes after "62 <DID>"; null if there are too few. A tyre is bytes 5-6 in millibar and its
     * temperature byte 7 minus 50 in °C (both checked against the instrument cluster); the oil value is a signed
     * 16-bit number minus 48 (OBDb formula, not checked on a car yet).
     */
    fun decode(data: List<Int>): Double? = when (this) {
        OIL_TEMP -> if (data.size < 2) null else (((data[0] shl 8) or data[1]).toShort().toInt() - OIL_OFFSET).toDouble()
        TIRE_TEMP_FRONT_LEFT, TIRE_TEMP_FRONT_RIGHT, TIRE_TEMP_REAR_LEFT, TIRE_TEMP_REAR_RIGHT ->
            if (data.size <= TIRE_TEMP_BYTE) null else (data[TIRE_TEMP_BYTE] - TIRE_TEMP_OFFSET).toDouble()
        else -> if (data.size < TIRE_BYTES) null else ((data[5] shl 8) or data[6]) / MILLIBAR_PER_BAR
    }

    private companion object {
        const val OIL_OFFSET = 48
        const val TIRE_BYTES = 7
        const val TIRE_TEMP_BYTE = 7
        const val TIRE_TEMP_OFFSET = 50
        const val MILLIBAR_PER_BAR = 1000.0
    }
}
