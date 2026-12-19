package com.bimmerpulse.data.logging

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class LogArchiverTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun zip_contains_every_file_with_its_content() {
        val a = tmp.newFile("a.log").apply { writeText("TX 010C\n") }
        val b = tmp.newFile("b.log").apply { writeText("RX 41 0C 1A F8\n") }

        val zip = LogArchiver.zip(listOf(a, b), File(tmp.root, "out/logs.zip"))

        ZipFile(zip).use { z ->
            val contents = z.entries().toList().associate { e -> e.name to z.getInputStream(e).reader().readText() }
            assertEquals(mapOf("a.log" to "TX 010C\n", "b.log" to "RX 41 0C 1A F8\n"), contents)
        }
    }

    @Test
    fun missing_files_are_skipped() {
        val a = tmp.newFile("a.log").apply { writeText("x") }

        val zip = LogArchiver.zip(listOf(a, File(tmp.root, "gone.log")), File(tmp.root, "logs.zip"))

        ZipFile(zip).use { assertEquals(listOf("a.log"), it.entries().toList().map { e -> e.name }) }
    }
}
