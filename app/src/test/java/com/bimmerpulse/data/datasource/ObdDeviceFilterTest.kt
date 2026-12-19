package com.bimmerpulse.data.datasource

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdDeviceFilterTest {

    // BluetoothClass.Device.Major values: COMPUTER 0x0100, PHONE 0x0200, AUDIO_VIDEO 0x0400,
    // PERIPHERAL 0x0500, WEARABLE 0x0700, HEALTH 0x0900.
    private val computer = 0x0100
    private val phone = 0x0200
    private val audio = 0x0400
    private val peripheral = 0x0500
    private val wearable = 0x0700

    @Test
    fun keeps_devices_with_an_obd_style_name_whatever_their_class() {
        listOf("OBDII", "obdii", "OBDLink CX", "ELM327 v2.1", "Vgate iCar Pro", "Veepeak OBDCheck", "V-LINK").forEach {
            assertTrue(it, ObdDeviceFilter.isLikelyObdAdapter(it, peripheral))
            assertTrue(it, ObdDeviceFilter.isLikelyObdAdapter(it, null))
        }
    }

    @Test
    fun keeps_unnamed_serial_adapters_that_report_no_or_a_generic_class() {
        assertTrue(ObdDeviceFilter.isLikelyObdAdapter("Wrx-mini2.1", ObdDeviceFilter.MAJOR_CLASS_UNCATEGORIZED))
        assertTrue(ObdDeviceFilter.isLikelyObdAdapter("Wrx-mini2.1", ObdDeviceFilter.MAJOR_CLASS_MISC))
        assertTrue(ObdDeviceFilter.isLikelyObdAdapter("Wrx-mini2.1", null))
        assertTrue(ObdDeviceFilter.isLikelyObdAdapter(null, null))
        assertTrue(ObdDeviceFilter.isLikelyObdAdapter("", ObdDeviceFilter.MAJOR_CLASS_UNCATEGORIZED))
    }

    @Test
    fun hides_mice_headsets_phones_computers_and_watches() {
        assertFalse(ObdDeviceFilter.isLikelyObdAdapter("MX Master 3", peripheral))
        assertFalse(ObdDeviceFilter.isLikelyObdAdapter("WH-1000XM5", audio))
        assertFalse(ObdDeviceFilter.isLikelyObdAdapter("Galaxy S24", phone))
        assertFalse(ObdDeviceFilter.isLikelyObdAdapter("DESKTOP-ABC", computer))
        assertFalse(ObdDeviceFilter.isLikelyObdAdapter("Galaxy Watch", wearable))
    }

    @Test
    fun a_known_class_does_not_hide_a_device_whose_name_says_obd() {
        assertTrue(ObdDeviceFilter.isLikelyObdAdapter("Car OBD Reader", audio))
    }
}
