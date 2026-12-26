package com.bimmerpulse.data.datasource

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** One byte-stream link to an adapter (an RFCOMM socket in the app, a fake in tests). */
interface ObdLink : Closeable {
    val inputStream: InputStream
    val outputStream: OutputStream

    /** Blocks until connected. Calling [close] from another thread aborts it with an IOException. */
    fun connect()
}

/** Platform access needed by [RealBluetoothDataSourceImpl]; separated so its logic is unit-testable. */
interface BluetoothTransport {
    val isSupported: Boolean

    /** Whether the phone's Bluetooth is turned on. */
    val isEnabled: Boolean get() = true

    fun pairedDevices(): List<BluetoothDeviceModel>

    /** Creates an unconnected link to [address]. */
    fun createLink(address: String): ObdLink

    /** Short platform state of the device for failure diagnostics (e.g. "bond=BONDED"); empty if unknown. */
    fun describe(address: String): String = ""
}

class AndroidBluetoothTransport(context: Context) : BluetoothTransport {

    private val adapter: BluetoothAdapter? =
        context.applicationContext.getSystemService(BluetoothManager::class.java)?.adapter

    override val isSupported: Boolean get() = adapter != null

    override val isEnabled: Boolean
        get() = try {
            adapter?.isEnabled == true
        } catch (_: SecurityException) {
            true // Unknown: let the connect attempt report the real problem.
        }

    @SuppressLint("MissingPermission")
    override fun pairedDevices(): List<BluetoothDeviceModel> = try {
        adapter?.bondedDevices?.map { device ->
            BluetoothDeviceModel(
                name = device.name ?: "Unknown Device",
                address = device.address,
                isBonded = true,
                isLikelyObdAdapter = ObdDeviceFilter.isLikelyObdAdapter(
                    name = device.name,
                    majorDeviceClass = device.bluetoothClass?.majorDeviceClass
                )
            )
        }.orEmpty()
    } catch (_: SecurityException) {
        emptyList()
    }

    @SuppressLint("MissingPermission")
    override fun describe(address: String): String = try {
        val bond = when (adapter?.getRemoteDevice(address)?.bondState) {
            BluetoothDevice.BOND_NONE -> "NONE"
            BluetoothDevice.BOND_BONDING -> "BONDING"
            BluetoothDevice.BOND_BONDED -> "BONDED"
            else -> "UNKNOWN"
        }
        "bond=$bond, bluetoothOn=${adapter?.isEnabled}"
    } catch (_: Exception) {
        ""
    }

    @SuppressLint("MissingPermission")
    override fun createLink(address: String): ObdLink {
        val bt = adapter ?: throw IOException("Bluetooth not supported on this device")
        // Discovery slows a connect down, but cancelling it needs BLUETOOTH_SCAN on Android 12+, which this
        // app never requests (it only uses bonded devices and never scans). Without that permission there
        // is nothing of ours to cancel, so a refusal must not fail the connection.
        try {
            bt.cancelDiscovery()
        } catch (_: SecurityException) {
        }
        val socket = bt.getRemoteDevice(address).createRfcommSocketToServiceRecord(SPP_UUID)
        return object : ObdLink {
            override val inputStream: InputStream get() = socket.inputStream
            override val outputStream: OutputStream get() = socket.outputStream
            override fun connect() = socket.connect()
            override fun close() = socket.close()
        }
    }

    private companion object {
        // Standard SPP (Serial Port Profile) UUID used by Bluetooth Classic OBD adapters.
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}
