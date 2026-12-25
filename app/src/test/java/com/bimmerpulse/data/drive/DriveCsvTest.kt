package com.bimmerpulse.data.drive

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.zip.ZipFile

class DriveCsvTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Seoul")
    private val start = LocalDateTime.of(2026, 12, 25, 14, 3, 5, 120_000_000).atZone(zone).toInstant().toEpochMilli()

    private fun rpm(at: Long, high: Int = 0x1A, low: Int = 0xF8) = DriveSample(start + at, "010C", listOf(high, low))
    private fun speed(at: Long, value: Int = 0x50) = DriveSample(start + at, "010D", listOf(value))
    private fun coolant(at: Long, value: Int = 0x7B) = DriveSample(start + at, "0105", listOf(value))

    private fun csv(samples: List<DriveSample>) = StringBuilder().also { DriveCsv.write(samples, it, zone) }.toString()

    private fun lines(samples: List<DriveSample>) = csv(samples).lines().filter { it.isNotEmpty() }

    /** The rows as column name -> cell. */
    private fun rows(samples: List<DriveSample>): List<Map<String, String>> {
        val lines = lines(samples)
        val header = lines.first().split(",")
        return lines.drop(1).map { line ->
            val cells = line.split(",")
            assertEquals("cells in: $line", header.size, cells.size)
            header.zip(cells).toMap()
        }
    }

    private fun Map<String, String>.number(column: String) = getValue(column).toDouble()

    @Test
    fun columns_follow_the_dashboard_order_with_unknown_signals_last() {
        val samples = listOf(
            DriveSample(start, "22DA25", listOf(0x01, 0x02)),
            coolant(100),
            speed(200),
            rpm(300)
        )

        assertEquals(
            "time,elapsed_s,engine_rpm,engine_rpm_raw,vehicle_speed,vehicle_speed_raw," +
                "coolant_temp,coolant_temp_raw,22DA25,22DA25_raw",
            lines(samples).first().trim()
        )
        val row = rows(samples).single()
        assertEquals("", row["22DA25"])
        assertEquals("01 02", row["22DA25_raw"])
    }

    @Test
    fun a_row_holds_one_polling_cycle_with_decoded_and_raw_values() {
        val rows = rows(listOf(rpm(0), speed(180), coolant(360), rpm(1_000, 0x0C, 0x80), speed(1_180, 0)))

        assertEquals(2, rows.size)
        assertEquals(1726.0, rows[0].number("engine_rpm"), 0.05)
        assertEquals("1A F8", rows[0]["engine_rpm_raw"])
        assertEquals(80.0, rows[0].number("vehicle_speed"), 0.05)
        assertEquals("50", rows[0]["vehicle_speed_raw"])
        assertEquals(83.0, rows[0].number("coolant_temp"), 0.05)
        assertEquals(800.0, rows[1].number("engine_rpm"), 0.05)
        assertEquals("0C 80", rows[1]["engine_rpm_raw"])
        assertEquals("00", rows[1]["vehicle_speed_raw"])
        // Not read in the second cycle.
        assertEquals("", rows[1]["coolant_temp"])
        assertEquals("", rows[1]["coolant_temp_raw"])
    }

    @Test
    fun a_long_cycle_stays_one_row_and_a_gap_of_more_than_2_seconds_between_values_splits_it() {
        fun manifold(at: Long) = DriveSample(start + at, "010B", listOf(0x64))

        // 4 s in total, but never more than 2 s after the value before.
        val long = rows(listOf(rpm(0), speed(2_000), coolant(4_000), manifold(5_500))).single()
        assertEquals("1A F8", long["engine_rpm_raw"])
        assertEquals("50", long["vehicle_speed_raw"])
        assertEquals("7B", long["coolant_temp_raw"])
        assertEquals("64", long["manifold_pressure_raw"])

        val split = rows(listOf(rpm(0), speed(1_500), coolant(3_501)))
        assertEquals(2, split.size)
        assertEquals("50", split[0]["vehicle_speed_raw"])
        assertEquals("", split[0]["coolant_temp_raw"])
        assertEquals("7B", split[1]["coolant_temp_raw"])
        assertEquals("", split[1]["engine_rpm_raw"])
    }

    @Test
    fun time_is_local_and_elapsed_counts_from_the_first_value() {
        val rows = rows(listOf(rpm(0), rpm(1_500), rpm(3_600_000)))

        assertTrue(rows[0].getValue("time"), rows[0].getValue("time").startsWith("2026-12-25T14:03:05.12"))
        assertTrue(rows[1].getValue("time"), rows[1].getValue("time").startsWith("2026-12-25T14:03:06.62"))
        assertEquals(0.0, rows[0].number("elapsed_s"), 0.001)
        assertEquals(1.5, rows[1].number("elapsed_s"), 0.001)
        assertEquals(3600.0, rows[2].number("elapsed_s"), 0.001)
    }

    @Test
    fun the_decimal_separator_is_a_point_on_a_phone_that_uses_a_comma() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val row = rows(listOf(rpm(0), rpm(1_500, 0x1A, 0xFA))).last()

            assertEquals(1726.5, row.number("engine_rpm"), 0.05)
            assertEquals(1.5, row.number("elapsed_s"), 0.001)
        } finally {
            Locale.setDefault(before)
        }
    }

    // ---- odometer ----

    private fun odometer(at: Long, vararg bytes: Int) = DriveSample(start + at, "01A6", bytes.toList())

    @Test
    fun the_odometer_has_a_column_in_km_and_one_with_its_raw_bytes() {
        val samples = listOf(
            rpm(0), odometer(100, 0x00, 0x03, 0x94, 0x47),
            rpm(1_000),
            rpm(2_000), odometer(2_100, 0x00, 0x03, 0x94, 0x48)
        )

        val header = lines(samples).first().trim().split(",")
        assertTrue("$header", "odometer" in header && "odometer_raw" in header)

        val rows = rows(samples)
        assertEquals(3, rows.size)
        assertEquals(23_456.7, rows[0].number("odometer"), 0.001)
        assertEquals("00 03 94 47", rows[0]["odometer_raw"])
        assertEquals("", rows[1]["odometer"])
        assertEquals("", rows[1]["odometer_raw"])
        assertEquals(23_456.8, rows[2].number("odometer"), 0.001)
        assertEquals("00 03 94 48", rows[2]["odometer_raw"])
    }

    // ---- BMW values read while driving ----

    @Test
    fun a_bmw_value_has_an_empty_column_and_one_with_all_its_raw_bytes() {
        val long = List(600) { it % 251 }
        val samples = listOf(
            rpm(0), DriveSample(start + 100, "18:22DA25", listOf(0x01, 0x0A, 0xFF)),
            rpm(2_500), DriveSample(start + 2_600, "29:22DC98", long)
        )

        val header = lines(samples).first().trim().split(",")
        listOf("18:22DA25", "18:22DA25_raw", "29:22DC98", "29:22DC98_raw").forEach {
            assertTrue("$it not in $header", it in header)
        }

        val rows = rows(samples)
        assertEquals(2, rows.size)
        assertEquals("", rows[0]["18:22DA25"]) // no formula, only raw bytes
        assertEquals("01 0A FF", rows[0]["18:22DA25_raw"])
        assertEquals("", rows[1]["29:22DC98"])
        assertEquals(long.joinToString(" ") { "%02X".format(it) }, rows[1]["29:22DC98_raw"])
    }

    // ---- files ----

    private fun exporter(store: DriveStore, dir: File) = DriveExporter(store, dir, zone)

    @Test
    fun one_drive_is_exported_as_a_csv_file_named_after_its_start() = runTest {
        val store = InMemoryDriveStore()
        val drive = store.seed(start, listOf(rpm(0), speed(180)))
        val dir = tmp.newFolder("out")

        val file = exporter(store, dir).export(listOf(drive))

        assertEquals("bimmerpulse-drive-20261225-140305.csv", file.name)
        assertEquals(dir.canonicalFile, file.parentFile?.canonicalFile)
        val text = file.readText()
        assertTrue(text, text.contains("engine_rpm_raw"))
        assertTrue(text, text.contains("1A F8"))
    }

    @Test
    fun several_drives_are_exported_as_a_zip_with_one_csv_each() = runTest {
        val store = InMemoryDriveStore()
        val first = store.seed(start, listOf(rpm(0, 0x11, 0x22)))
        val second = store.seed(start + 3_600_000, listOf(rpm(3_600_000, 0x33, 0x44)))

        val file = exporter(store, tmp.newFolder("out")).export(listOf(second, first))

        assertTrue(file.name, file.name.startsWith("bimmerpulse-drives-") && file.name.endsWith(".zip"))
        ZipFile(file).use { zip ->
            val texts = zip.entries().toList().associate { entry ->
                entry.name to zip.getInputStream(entry).bufferedReader().readText()
            }
            assertEquals(
                setOf("bimmerpulse-drive-20261225-140305.csv", "bimmerpulse-drive-20261225-150305.csv"), texts.keys
            )
            val early = texts.getValue("bimmerpulse-drive-20261225-140305.csv")
            val late = texts.getValue("bimmerpulse-drive-20261225-150305.csv")
            assertTrue(early, early.contains("11 22") && !early.contains("33 44"))
            assertTrue(late, late.contains("33 44") && !late.contains("11 22"))
        }
    }
}
