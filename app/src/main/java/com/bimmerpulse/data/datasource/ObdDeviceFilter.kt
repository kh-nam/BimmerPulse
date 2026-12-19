package com.bimmerpulse.data.datasource

/**
 * Decides which paired Bluetooth devices can plausibly be an OBD-II adapter, so the list does not
 * show mice, headsets, watches and phones. Pure Kotlin (the Android class code is passed in).
 *
 * Cheap ELM327 clones advertise either a telling name ("OBDII", "ELM327", "Vgate iCar") or no Bluetooth
 * class at all. So a device is kept when
 *  - its name contains an OBD keyword, or
 *  - its major class is "uncategorized" or "miscellaneous" (what a bare serial adapter reports)
 *    or unknown (no class information).
 * A device with a clearly different class (audio, phone, computer, peripheral, wearable, ...) is
 * hidden unless its name says OBD. The UI offers "show all" for the rare adapter that gets this wrong.
 */
object ObdDeviceFilter {

    /** android.bluetooth.BluetoothClass.Device.Major.MISC / UNCATEGORIZED. */
    const val MAJOR_CLASS_MISC = 0x0000
    const val MAJOR_CLASS_UNCATEGORIZED = 0x1F00

    private val NAME_KEYWORDS = listOf(
        "OBD", "ELM", "VGATE", "ICAR", "VEEPEAK", "KONNWEI", "VLINK", "V-LINK", "SCANTOOL", "BAFX", "LELINK"
    )

    /**
     * @param name the device's Bluetooth name (may be blank)
     * @param majorDeviceClass `BluetoothClass.majorDeviceClass`, or null if the device reports no class
     */
    fun isLikelyObdAdapter(name: String?, majorDeviceClass: Int?): Boolean {
        val upper = name.orEmpty().uppercase()
        if (NAME_KEYWORDS.any { it in upper }) return true
        return majorDeviceClass == null ||
            majorDeviceClass == MAJOR_CLASS_UNCATEGORIZED ||
            majorDeviceClass == MAJOR_CLASS_MISC
    }
}
