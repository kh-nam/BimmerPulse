package com.bimmerpulse.data.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ObdSessionLoggerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private var now = 1_000_000L
    private fun logger(dir: File = File(tmp.root, "logs"), header: List<String> = emptyList()) =
        ObdSessionLogger(dir, headerLines = { header }, clock = { now })

    private fun dataLines(file: File) = file.readLines().filterNot { it.startsWith("#") }

    @Test
    fun deleteLogFile_removes_an_older_log_and_keeps_the_others() {
        val dir = File(tmp.root, "logs").apply { mkdirs() }
        val old = File(dir, "bimmerpulse-20200101-000000.log").apply { writeText("x") }
        val other = File(dir, "bimmerpulse-20200102-000000.log").apply { writeText("y") }
        val logger = logger(dir)

        assertTrue(logger.deleteLogFile(old))

        assertFalse(old.exists())
        assertTrue(other.exists())
        assertEquals(listOf(other), logger.listLogFiles())
    }

    @Test
    fun deleteLogFile_refuses_files_it_does_not_manage() {
        val dir = File(tmp.root, "logs").apply { mkdirs() }
        val outside = File(tmp.root, "secret.log").apply { writeText("keep") }
        val notALog = File(dir, "notes.txt").apply { writeText("keep") }
        val traversal = File(dir, "../secret.log")
        val logger = logger(dir)

        assertFalse(logger.deleteLogFile(outside))
        assertFalse(logger.deleteLogFile(notALog))
        assertFalse(logger.deleteLogFile(traversal))
        assertFalse(logger.deleteLogFile(File(dir, "missing.log")))

        assertTrue(outside.exists() && notALog.exists())
    }

    @Test
    fun deleting_the_current_log_makes_the_next_entry_start_a_fresh_file() {
        val logger = logger()
        logger.log(LogType.TX, "ATZ")
        val first = logger.currentFile!!

        assertTrue(logger.deleteLogFile(first))
        assertNull(logger.currentFile)
        assertFalse(first.exists())

        logger.log(LogType.TX, "ATE1")

        val second = logger.currentFile!!
        assertTrue(second.exists())
        assertTrue(second.readLines().first().startsWith("# BimmerPulse OBD session log"))
        assertEquals(listOf("       0 TX    ATE1"), dataLines(second))
    }

    @Test
    fun deleteAllLogFiles_removes_every_log_including_the_current_one() {
        val dir = File(tmp.root, "logs").apply { mkdirs() }
        File(dir, "bimmerpulse-20200101-000000.log").writeText("a")
        File(dir, "bimmerpulse-20200102-000000-p2.log").writeText("b")
        val keepMe = File(dir, "readme.txt").apply { writeText("c") }
        val logger = logger(dir)
        logger.log(LogType.NOTE, "now")

        assertEquals(3, logger.deleteAllLogFiles())

        assertTrue(logger.listLogFiles().isEmpty())
        assertNull(logger.currentFile)
        assertTrue(keepMe.exists())
        assertEquals(0, logger.deleteAllLogFiles())
    }

    @Test
    fun format_aligns_columns() {
        assertEquals("    1234 TX    010C", ObdSessionLogger.format(1234, LogType.TX, "010C"))
        assertEquals("       0 STATE Connected", ObdSessionLogger.format(0, LogType.STATE, "Connected"))
    }

    @Test
    fun sanitize_makes_control_characters_visible_and_single_line() {
        assertEquals("41 0C 1A F8\\r\\n>", ObdSessionLogger.sanitize("41 0C 1A F8\r\n>"))
        assertEquals("a\\x01b", ObdSessionLogger.sanitize("a\u0001b"))
    }

    @Test
    fun sanitize_masks_mac_addresses_but_keeps_last_octet() {
        assertEquals(
            "Connected address=XX:XX:XX:XX:XX:55 mock=false",
            ObdSessionLogger.sanitize("Connected address=00:11:22:33:44:55 mock=false")
        )
        assertEquals("XX:XX:XX:XX:XX:FF", ObdSessionLogger.sanitize("aa:bb:cc:dd:ee:ff"))
    }

    @Test
    fun sanitize_leaves_hex_payloads_untouched() {
        assertEquals("62 10 03 50 1F", ObdSessionLogger.sanitize("62 10 03 50 1F"))
    }

    @Test
    fun file_is_created_lazily_on_first_entry() {
        val dir = File(tmp.root, "logs")
        val logger = logger(dir)

        assertNull(logger.currentFile)
        assertFalse(dir.exists())

        logger.log(LogType.TX, "ATZ")

        assertNotNull(logger.currentFile)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun header_contains_custom_lines_and_is_sanitized() {
        val logger = logger(header = listOf("app=BimmerPulse 1.0", "adapter=00:11:22:33:44:55"))
        logger.log(LogType.NOTE, "x")

        val header = logger.currentFile!!.readLines().takeWhile { it.startsWith("#") }
        assertTrue(header.any { it == "# app=BimmerPulse 1.0" })
        assertTrue(header.any { it == "# adapter=XX:XX:XX:XX:XX:55" })
        assertTrue(header.any { it.startsWith("# startedAt=") })
    }

    @Test
    fun entries_are_appended_in_order_with_elapsed_time() {
        val logger = logger()
        now = 1_000_000L
        logger.log(LogType.TX, "010C")
        now += 55
        logger.log(LogType.RX, "41 0C 1A F8\r\n>")

        assertEquals(
            listOf("       0 TX    010C", "      55 RX    41 0C 1A F8\\r\\n>"),
            dataLines(logger.currentFile!!)
        )
    }

    @Test
    fun second_logger_in_same_second_gets_a_different_file() {
        val a = logger().also { it.log(LogType.NOTE, "a") }
        val b = logger().also { it.log(LogType.NOTE, "b") }

        assertNotEquals(a.currentFile, b.currentFile)
        assertTrue(b.currentFile!!.name.endsWith("-2.log"))
    }

    @Test
    fun latestLogFile_is_null_when_nothing_exists() {
        assertNull(logger().latestLogFile())
    }

    @Test
    fun latestLogFile_falls_back_to_previous_session_until_something_is_logged() {
        val first = logger().also { it.log(LogType.NOTE, "old session") }
        val second = logger()

        assertEquals(first.currentFile, second.latestLogFile())

        second.log(LogType.NOTE, "new session")
        assertEquals(second.currentFile, second.latestLogFile())
    }

    @Test
    fun large_file_continues_in_a_new_part() {
        val dir = File(tmp.root, "logs")
        val logger = ObdSessionLogger(dir, clock = { now }, maxFileBytes = 300)

        repeat(20) { logger.log(LogType.RX, "41 0C 1A F8 - line $it") }

        val files = logger.listLogFiles()
        assertTrue(files.size >= 2)
        assertTrue(files.any { it.name.contains("-p2") })
        assertTrue(logger.currentFile!!.readLines().first().contains("(part "))
        // Nothing lost across parts.
        assertEquals(20, files.sumOf { f -> dataLines(f).size })
    }

    @Test
    fun old_logs_beyond_the_limit_are_pruned_when_a_new_session_starts() {
        val dir = File(tmp.root, "logs")
        val old = (1..5).map { i ->
            File(dir.apply { mkdirs() }, "bimmerpulse-old-$i.log").apply { writeText("x"); setLastModified(i * 1_000L) }
        }

        val logger = ObdSessionLogger(dir, clock = { now }, maxFiles = 3)
        logger.log(LogType.NOTE, "new session")

        val kept = logger.listLogFiles()
        assertEquals(3, kept.size)
        assertEquals(logger.currentFile, kept.first())
        // The two newest old logs survive, the three oldest are deleted.
        assertEquals(listOf(old[4], old[3]), kept.drop(1))
    }

    @Test
    fun listLogFiles_is_newest_first_and_ignores_other_files() {
        val dir = File(tmp.root, "logs").apply { mkdirs() }
        val older = File(dir, "a.log").apply { writeText("x"); setLastModified(1_000L) }
        val newer = File(dir, "b.log").apply { writeText("x"); setLastModified(2_000L) }
        File(dir, "notes.txt").writeText("x")

        assertEquals(listOf(newer, older), logger(dir).listLogFiles())
    }

    @Test
    fun io_failure_never_throws() {
        val notADirectory = tmp.newFile("blocker")

        val logger = logger(notADirectory)
        logger.log(LogType.TX, "010C") // must not throw

        assertNull(logger.currentFile)
    }
}
