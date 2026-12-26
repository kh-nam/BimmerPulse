package com.bimmerpulse.data.datasource

import com.bimmerpulse.data.parser.ObdResponseFramer
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bluetooth Classic (SPP) OBD adapter.
 *
 * Every connect/disconnect starts a new "generation". Background events (read errors, a
 * connect finishing late) only change the state if they belong to the current generation,
 * so a user disconnect never ends up as "Error", and a disconnect pressed while the blocking
 * connect is in progress aborts it instead of being overwritten by "Connected".
 */
class RealBluetoothDataSourceImpl(
    private val transport: BluetoothTransport,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxConnectAttempts: Int = 3,
    private val retryDelayMs: Long = 1_000,
    private val clockMs: () -> Long = System::currentTimeMillis
) : BluetoothDataSource {

    private val lock = Any()
    private val generation = AtomicInteger(0)
    private var link: ObdLink? = null // guarded by lock
    private var readJob: Job? = null // guarded by lock

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: Flow<ConnectionState> = _connectionState.asStateFlow()

    private val _incomingDataStream = MutableSharedFlow<String>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    override val incomingDataStream: Flow<String> = _incomingDataStream.asSharedFlow()

    override fun getPairedDevices(): List<BluetoothDeviceModel> = transport.pairedDevices()

    override suspend fun connect(device: BluetoothDeviceModel): Boolean {
        if (!transport.isSupported) {
            _connectionState.value = ConnectionState.Error("Bluetooth not supported on this device")
            return false
        }
        if (!transport.isEnabled) {
            // Nothing to try: every attempt would fail the same way. A new generation still ends an older attempt.
            synchronized(lock) {
                generation.incrementAndGet()
                _connectionState.value = ConnectionState.Error(BLUETOOTH_OFF, "bluetoothOn=false")
            }
            closeLink()
            return false
        }
        val gen = synchronized(lock) {
            generation.incrementAndGet().also { _connectionState.value = ConnectionState.Connecting(device.name) }
        }

        // The connect call blocks, so run it off the caller's (Main) dispatcher.
        return withContext(ioDispatcher) {
            // A cheap clone adapter often misses the first page (field log: PAGE_TIMEOUT after ~6.4 s, then it
            // connected in 2.8 s), so a failed attempt is retried on a fresh socket before giving up.
            val failures = mutableListOf<String>()
            var lastError: Exception? = null
            for (attempt in 1..maxConnectAttempts) {
                closeLink() // Also a reconnect after a read error must not leak the previous socket.
                if (attempt > 1) {
                    delay(retryDelayMs)
                    if (!isCurrent(gen)) return@withContext false
                }
                val startedAt = clockMs()
                try {
                    val newLink = transport.createLink(device.address)
                    val registered = synchronized(lock) {
                        (gen == generation.get()).also { if (it) link = newLink }
                    }
                    if (!registered) {
                        newLink.close()
                        return@withContext false
                    }

                    newLink.connect() // disconnect() closes the link to abort this.

                    val stillCurrent = synchronized(lock) {
                        (gen == generation.get()).also { current ->
                            if (current) {
                                _connectionState.value = ConnectionState.Connected(device.name, device.address, isMock = false)
                                startReading(newLink, gen)
                            }
                        }
                    }
                    if (!stillCurrent) newLink.close()
                    return@withContext stillCurrent
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!isCurrent(gen)) return@withContext false // aborted by disconnect(), not a failure
                    lastError = e
                    failures += "${e.javaClass.simpleName} after ${clockMs() - startedAt} ms"
                    // Retrying cannot fix a missing permission or a malformed address.
                    if (e is SecurityException || e is IllegalArgumentException) break
                }
            }
            val message = when (lastError) {
                is SecurityException -> PERMISSION_MISSING
                is IllegalArgumentException -> BAD_ADDRESS
                // Field log: a dual-mode adapter held over BLE by another app (Torque) never answered the classic
                // page (PAGE_TIMEOUT on every attempt), so point the user at that likely cause.
                else -> ADAPTER_BUSY
            }
            val details = listOf(
                "${failures.size} attempt(s): ${failures.joinToString(", ")}",
                "last error: ${lastError?.localizedMessage}",
                transport.describe(device.address)
            ).filter { it.isNotEmpty() }.joinToString("; ")
            failIfCurrent(gen, message, details)
            false
        }
    }

    private companion object {
        // Shown as is on the dashboard, so short and without technical details (those go to Error.details).
        const val BLUETOOTH_OFF = "Bluetooth is off. Turn it on, then tap Retry."
        const val PERMISSION_MISSING =
            "BimmerPulse needs the Bluetooth permission. Allow it in the app settings, then tap Retry."
        const val BAD_ADDRESS = "This OBD adapter can't be used. Choose the OBD adapter again."
        const val ADAPTER_BUSY =
            "Couldn't connect to the OBD adapter. Close other apps that use it (e.g. Torque), then tap Retry."
    }

    private fun isCurrent(gen: Int): Boolean = synchronized(lock) { gen == generation.get() }

    override suspend fun disconnect() {
        // State first: when the link is closed below, the reader sees an old generation and stays quiet.
        synchronized(lock) {
            generation.incrementAndGet()
            _connectionState.value = ConnectionState.Disconnected
        }
        withContext(ioDispatcher) { closeLink() }
    }

    override suspend fun sendCommand(command: String): Boolean {
        val out = synchronized(lock) {
            link?.takeIf { _connectionState.value is ConnectionState.Connected }?.outputStream
        } ?: return false
        return withContext(ioDispatcher) {
            try {
                val formatted = if (command.endsWith("\r")) command else "$command\r"
                out.write(formatted.toByteArray(Charsets.US_ASCII))
                out.flush()
                true
            } catch (e: Exception) {
                false
            }
        }
    }

    /** Must be called holding [lock]. */
    private fun startReading(source: ObdLink, gen: Int) {
        readJob?.cancel()
        readJob = scope.launch {
            val buffer = ByteArray(1024)
            val framer = ObdResponseFramer()
            try {
                val input = source.inputStream
                while (isActive) {
                    val bytesRead = input.read(buffer)
                    if (bytesRead < 0) {
                        failIfCurrent(gen, "The OBD adapter closed the connection. Tap Retry to reconnect.")
                        break
                    }
                    // A response is complete only at the '>' prompt and may span several chunks.
                    framer.feed(String(buffer, 0, bytesRead, Charsets.US_ASCII)).forEach { _incomingDataStream.emit(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failIfCurrent(
                    gen,
                    "Lost the connection to the OBD adapter. Tap Retry to reconnect.",
                    "read failed: ${e.javaClass.simpleName}: ${e.localizedMessage}"
                )
            }
        }
    }

    /** Reports an error only if [gen] is still the active connection attempt. */
    private fun failIfCurrent(gen: Int, message: String, details: String = "") {
        val current = synchronized(lock) {
            (gen == generation.get()).also { if (it) _connectionState.value = ConnectionState.Error(message, details) }
        }
        if (current) closeLink()
    }

    private fun closeLink() {
        val (job, oldLink) = synchronized(lock) {
            val pair = readJob to link
            readJob = null
            link = null
            pair
        }
        job?.cancel()
        try {
            oldLink?.close()
        } catch (_: Exception) {
        }
    }
}
