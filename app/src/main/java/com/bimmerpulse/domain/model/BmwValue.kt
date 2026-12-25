package com.bimmerpulse.domain.model

/** A value read from a BMW ECU with UDS service 22 that the dashboard can show as a gauge. */
enum class BmwValue(val ecu: String, val did: String) {
    OIL_TEMP("18", "DA25"),
    TIRE_FRONT_LEFT("29", "DC98"),
    TIRE_FRONT_RIGHT("29", "DC99"),
    TIRE_REAR_LEFT("29", "DC9A"),
    TIRE_REAR_RIGHT("29", "DC9B");

    /**
     * Converts the bytes after "62 <DID>"; null if there are too few. OBDb formulas: a tyre is bytes 5-6 in
     * millibar (checked against the instrument cluster); the oil value is a signed 16-bit number minus 48
     * (not checked on a car yet).
     */
    fun decode(data: List<Int>): Double? = when (this) {
        OIL_TEMP -> if (data.size < 2) null else (((data[0] shl 8) or data[1]).toShort().toInt() - OIL_OFFSET).toDouble()
        else -> if (data.size < TIRE_BYTES) null else ((data[5] shl 8) or data[6]) / MILLIBAR_PER_BAR
    }

    private companion object {
        const val OIL_OFFSET = 48
        const val TIRE_BYTES = 7
        const val MILLIBAR_PER_BAR = 1000.0
    }
}
