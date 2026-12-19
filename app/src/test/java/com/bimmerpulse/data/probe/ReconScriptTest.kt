package com.bimmerpulse.data.probe

import com.bimmerpulse.data.filter.CommandWhitelistFilter
import com.bimmerpulse.data.session.AdapterInit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconScriptTest {

    private val allCommands = ReconScript.steps().flatMap { it.commands }

    @Test
    fun every_command_passes_the_read_only_whitelist() {
        val filter = CommandWhitelistFilter()
        val rejected = allCommands.filterNot { filter.isAllowed(it) }
        assertEquals("not whitelisted: $rejected", emptyList<String>(), rejected)
    }

    @Test
    fun never_reads_the_vin_or_any_mode_09() {
        assertFalse(allCommands.any { it.startsWith("09") })
        assertFalse(allCommands.any { it.uppercase().startsWith("22F190") })
    }

    @Test
    fun ends_by_restoring_the_default_adapter_setup() {
        assertEquals(AdapterInit.COMMANDS, ReconScript.steps().last().commands)
    }

    @Test
    fun every_ecu_probe_resets_the_addressing_afterwards() {
        val probes = ReconScript.steps().filter { it.title.startsWith("ECU address probe") }
        assertEquals(ReconScript.ECU_CANDIDATES.size, probes.size)
        probes.forEach {
            assertEquals(ReconScript.ADDRESSING_RESTORE, it.commands.takeLast(ReconScript.ADDRESSING_RESTORE.size))
        }
    }

    @Test
    fun every_physical_uds_probe_uses_headers_and_resets_the_setup_afterwards() {
        val probes = ReconScript.steps().filter { it.title.startsWith("Physical UDS probe") }
        assertEquals(ReconScript.PHYSICAL_ECUS.size, probes.size)
        probes.forEach {
            assertTrue(it.commands.first() == "ATH1")
            assertTrue(it.commands.any { c -> c.startsWith("ATSH7E") })
            assertTrue(it.commands.containsAll(ReconScript.UDS_PROBE_COMMANDS))
            assertEquals(ReconScript.ADDRESSING_RESTORE, it.commands.takeLast(ReconScript.ADDRESSING_RESTORE.size))
        }
    }

    @Test
    fun every_step_that_changes_the_adapter_setup_restores_it() {
        val changing = Regex("^AT(SH[0-9A-F]+|CEA[0-9A-F]{2}|CRA[0-9A-F]+|CF[0-9A-F]+|CM[0-9A-F]+|H1)$")
        ReconScript.steps().filter { step -> step.commands.any { changing.matches(it) } }.forEach {
            assertEquals(
                it.title,
                ReconScript.ADDRESSING_RESTORE,
                it.commands.takeLast(ReconScript.ADDRESSING_RESTORE.size)
            )
        }
    }

    @Test
    fun the_short_adapter_timeout_is_undone_before_the_next_experiment() {
        val commands = allCommands
        val short = commands.indexOf(ReconScript.SHORT_TIMEOUT_COMMAND)
        val default = commands.indexOf(ReconScript.DEFAULT_TIMEOUT_COMMAND)
        assertTrue(short in 0 until default)
        // Only the (repeated) speed sample step sits in between; allCommands lists a step once.
        assertEquals(ReconScript.SPEED_SAMPLE_COMMANDS, commands.subList(short + 1, default))
        val sample = ReconScript.steps().first { it.title == "Response speed sample (ATST19)" }
        assertEquals(ReconScript.SPEED_EXPERIMENT_CYCLES, sample.repeat)
    }

    @Test
    fun measures_the_response_count_variant_of_the_speed_sample() {
        assertTrue(allCommands.containsAll(ReconScript.SPEED_SAMPLE_ONE_RESPONSE_COMMANDS))
        assertEquals(listOf("010C1", "010D1", "01051", "01421"), ReconScript.SPEED_SAMPLE_ONE_RESPONSE_COMMANDS)
    }

    @Test
    fun asks_all_the_supported_pid_windows_not_just_the_first_four() {
        assertTrue(allCommands.containsAll(listOf("0180", "01A0")))
    }

    @Test
    fun the_script_is_short_enough_to_finish_in_minutes() {
        assertTrue(ReconScript.totalCommands in 60..260)
    }

    @Test
    fun the_bmw_did_step_uses_the_documented_addressing_and_only_reads_mode_22() {
        val step = ReconScript.steps().first { it.title.startsWith("BMW DME candidate DIDs") }
        assertEquals(listOf("ATH1", "ATSH6F1", "ATCEA12", "ATCRA612"), step.commands.take(4))
        val dids = step.commands.drop(4).dropLast(ReconScript.ADDRESSING_RESTORE.size)
        assertEquals(ReconScript.BMW_DME_CANDIDATE_DIDS.map { it.first }, dids)
        assertTrue(dids.all { Regex("^22[0-9A-F]{4}$").matches(it) })
        assertEquals(dids.toSet(), step.labels.keys)
        assertEquals(dids.size, dids.toSet().size)
    }

    @Test
    fun the_oil_temperature_candidates_are_requested() {
        val oil = ReconScript.BMW_DME_CANDIDATE_DIDS.filter { "oil" in it.second }.map { it.first }
        assertEquals(listOf("224402", "224408", "224425", "225822"), oil)
    }

    @Test
    fun the_did_step_is_followed_by_standard_pids_to_calibrate_the_formulas() {
        val steps = ReconScript.steps()
        val didIndex = steps.indexOfFirst { it.title.startsWith("BMW DME candidate DIDs") }
        assertEquals(ReconScript.CROSS_CHECK_COMMANDS, steps[didIndex + 1].commands)
        assertTrue("0105" in ReconScript.CROSS_CHECK_COMMANDS && "010B" in ReconScript.CROSS_CHECK_COMMANDS)
    }

    @Test
    fun the_first_uds_probe_is_the_documented_dme_did() {
        assertEquals("224300", ReconScript.UDS_PROBE_COMMANDS.first())
    }
}
