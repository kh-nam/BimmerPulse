package com.bimmerpulse.data.datasource

import com.bimmerpulse.data.filter.CommandWhitelistFilter
import com.bimmerpulse.domain.repository.BluetoothDataSource

/**
 * Decorator that puts the [CommandWhitelistFilter] in front of any [BluetoothDataSource],
 * so no write/control command can reach the adapter regardless of the implementation.
 */
class ReadOnlyBluetoothDataSource(
    private val delegate: BluetoothDataSource,
    private val filter: CommandWhitelistFilter = CommandWhitelistFilter()
) : BluetoothDataSource by delegate {

    /** @throws com.bimmerpulse.data.filter.ForbiddenCommandException for non-whitelisted commands. */
    override suspend fun sendCommand(command: String): Boolean =
        delegate.sendCommand(filter.requireAllowed(command))
}
