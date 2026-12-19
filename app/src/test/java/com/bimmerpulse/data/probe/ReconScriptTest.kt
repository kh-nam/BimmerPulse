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
    fun the_script_is_short_enough_to_finish_in_minutes() {
        assertTrue(ReconScript.totalCommands in 50..200)
    }
}
