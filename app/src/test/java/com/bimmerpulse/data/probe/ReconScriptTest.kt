package com.bimmerpulse.data.probe

import com.bimmerpulse.data.filter.CommandWhitelistFilter
import com.bimmerpulse.data.session.AdapterInit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconScriptTest {

    private val steps = ReconScript.steps()
    private val allCommands = steps.flatMap { it.commands }

    /** Commands that leave the adapter in a non-default state until they are restored. */
    private val changing = Regex("^AT(SH[0-9A-F]+|CEA[0-9A-F]{2}|CRA[0-9A-F]+|CF[0-9A-F]+|CM[0-9A-F]+|H1|AT[02]|ST[0-9A-F]{2})$")
    private val restore = ReconScript.ADDRESSING_RESTORE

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
        assertEquals(AdapterInit.COMMANDS, steps.last().commands)
    }

    @Test
    fun every_step_that_changes_the_adapter_setup_restores_it() {
        val offenders = steps
            .filter { step -> step.commands.any { changing.matches(it) && it !in restore } }
            .filterNot { it.commands.takeLast(restore.size) == restore }
            .map { it.title }
        assertEquals("steps that leave the adapter changed: $offenders", emptyList<String>(), offenders)
    }

    @Test
    fun the_restore_list_undoes_everything_the_script_can_change() {
        assertTrue("ATH0" in restore && "ATAT1" in restore && "ATST32" in restore)
        assertTrue("ATCEA" in restore && "ATCRA" in restore && "ATSH7DF" in restore)
    }

    @Test
    fun every_ecu_probe_uses_the_long_wait_and_the_documented_framing() {
        val probes = steps.filter { it.title.startsWith("ECU address probe") }
        assertEquals(ReconScript.ECU_CANDIDATES.size, probes.size)
        probes.forEach { step ->
            assertEquals(step.title, "ATH1", step.commands[0])
            assertEquals(step.title, "ATSH6F1", step.commands[1])
            assertTrue(step.title, step.commands[2].startsWith("ATCEA"))
            assertEquals(step.title, "ATCRA6" + step.commands[2].removePrefix("ATCEA"), step.commands[3])
            assertEquals(step.title, ReconScript.ADAPTIVE_TIMING_OFF, step.commands[4])
            assertEquals(step.title, ReconScript.LONG_TIMEOUT_COMMAND, step.commands[5])
            assertEquals(step.title, ReconScript.UDS_PROBE_COMMANDS, step.commands.subList(6, 6 + 2))
        }
        // The engine ECU (0x12) is the documented one and probed first.
        assertEquals("12", ReconScript.ECU_CANDIDATES.first().first)
    }

    @Test
    fun the_any_reply_probe_opens_the_receive_filter_and_waits_long() {
        val step = steps.single { it.title.startsWith("ECU any-reply probe") }
        assertTrue("ATCM000" in step.commands && "ATCF000" in step.commands)
        assertTrue(ReconScript.LONG_TIMEOUT_COMMAND in step.commands)
        assertEquals(restore, step.commands.takeLast(restore.size))
    }

    @Test
    fun the_long_adapter_wait_fits_inside_the_command_timeout() {
        // ATSTFF = 255 * 4 ms = 1020 ms; the session timeout of the probing steps must be longer.
        steps.filter { ReconScript.LONG_TIMEOUT_COMMAND in it.commands }.forEach {
            assertTrue(it.title, it.timeoutMs > 1_020)
        }
    }

    @Test
    fun physical_speed_experiments_address_only_the_engine_ecu_and_measure_the_same_pids() {
        val experiments = steps.filter { it.title.startsWith("Response speed, physical") }
        assertEquals(2, experiments.size)
        experiments.forEach { step ->
            assertEquals("ATSH${ReconScript.PHYSICAL_REQUEST_ID}", step.commands[0])
            assertEquals("ATCRA${ReconScript.PHYSICAL_RESPONSE_ID}", step.commands[1])
            val sample = step.commands.filter { it in ReconScript.SPEED_SAMPLE_COMMANDS }
            assertEquals(ReconScript.SPEED_SAMPLE_COMMANDS.size * ReconScript.SPEED_SAMPLE_CYCLES, sample.size)
        }
        assertTrue(ReconScript.AGGRESSIVE_ADAPTIVE_TIMING in experiments[1].commands)
        assertFalse(ReconScript.AGGRESSIVE_ADAPTIVE_TIMING in experiments[0].commands)
    }

    @Test
    fun the_functional_baseline_is_still_measured() {
        val baseline = steps.single { it.title == "Response speed sample" }
        assertEquals(ReconScript.SPEED_SAMPLE_CYCLES, baseline.repeat)
        assertEquals(ReconScript.SPEED_SAMPLE_COMMANDS, baseline.commands)
    }

    @Test
    fun the_bmw_did_step_uses_the_documented_addressing_and_only_reads_mode_22() {
        val step = steps.single { it.title.startsWith("BMW DME candidate DIDs") }
        assertEquals(listOf("ATH1", "ATSH6F1", "ATCEA12", "ATCRA612"), step.commands.take(4))
        assertTrue(ReconScript.LONG_TIMEOUT_COMMAND in step.commands)
        val dids = step.commands.filter { it.startsWith("22") }
        assertEquals(ReconScript.BMW_DME_CANDIDATE_DIDS.map { it.first }, dids)
        assertTrue(dids.all { Regex("^22[0-9A-F]{4}$").matches(it) })
        assertEquals(dids.toSet(), step.labels.keys)
        assertEquals(dids.size, dids.toSet().size)
        assertEquals(restore, step.commands.takeLast(restore.size))
    }

    @Test
    fun the_oil_temperature_candidates_are_requested() {
        val oil = ReconScript.BMW_DME_CANDIDATE_DIDS.filter { "oil" in it.second }.map { it.first }
        assertEquals(listOf("224402", "224408", "224425", "225822"), oil)
    }

    @Test
    fun the_did_step_is_followed_by_standard_pids_to_calibrate_the_formulas() {
        val didIndex = steps.indexOfFirst { it.title.startsWith("BMW DME candidate DIDs") }
        assertEquals(ReconScript.CROSS_CHECK_COMMANDS, steps[didIndex + 1].commands)
        assertTrue("0105" in ReconScript.CROSS_CHECK_COMMANDS && "010B" in ReconScript.CROSS_CHECK_COMMANDS)
    }

    @Test
    fun the_adapter_is_identified_and_its_bmw_addressing_support_is_checked_before_any_probe() {
        val index = steps.indexOfFirst { it.title == "OBD adapter capability check" }
        val firstProbe = steps.indexOfFirst { it.title.startsWith("ECU address probe") }
        assertTrue(index in 0 until firstProbe)
        val step = steps[index]
        assertEquals(ReconScript.ADAPTER_CAPABILITY_COMMANDS + restore, step.commands)
        assertTrue("AT@1" in step.commands && "ATCEA12" in step.commands)
        // ATI (firmware string) is asked in the step right before.
        assertEquals("ATI", steps[index - 1].commands.first())
        assertEquals(step.commands.filter { it in ReconScript.ADAPTER_CAPABILITY_COMMANDS }.toSet(), step.labels.keys)
    }

    @Test
    fun the_first_uds_probe_is_the_documented_dme_did() {
        assertEquals("224300", ReconScript.UDS_PROBE_COMMANDS.first())
    }

    @Test
    fun proven_useless_experiments_are_gone() {
        // The first two field logs showed the clone ignores ATST19 and the response-count digit, and
        // that 7E0/7E1/7E2 plain UDS 22 is either "not supported" (7F 2211) or absent.
        assertFalse("ATST19" in allCommands)
        assertFalse(allCommands.any { it.length == 5 && it.startsWith("01") })
        assertFalse(allCommands.any { it.startsWith("ATSH7E1") || it.startsWith("ATSH7E2") })
    }

    @Test
    fun asks_all_the_supported_pid_windows_not_just_the_first_four() {
        assertTrue(allCommands.containsAll(listOf("0180", "01A0", "01C0")))
    }

    @Test
    fun the_script_is_short_enough_to_finish_in_minutes() {
        assertTrue(ReconScript.totalCommands in 60..280)
    }
}
