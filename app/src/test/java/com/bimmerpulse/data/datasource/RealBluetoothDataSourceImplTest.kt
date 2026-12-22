package com.bimmerpulse.data.datasource

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class RealBluetoothDataSourceImplTest {

    /** Blocking stream fed by the test; close() delivers end-of-stream like a closed socket. */
    private class QueueInputStream : InputStream() {
        private val queue = LinkedBlockingQueue<Int>()
        fun feed(text: String) = text.forEach { queue.put(it.code) }

        override fun read(): Int = queue.take().also { if (it == EOF) queue.put(EOF) }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val first = queue.take()
            if (first == EOF) {
                queue.put(EOF)
                return -1
            }
            b[off] = first.toByte()
            var n = 1
            while (n < len) {
                val next = queue.peek() ?: break
                if (next == EOF) break
                b[off + n++] = queue.poll()!!.toByte()
            }
            return n
        }

        override fun close() = queue.put(EOF)

        private companion object {
            const val EOF = -1
        }
    }

    private class FakeLink(private val blockConnect: Boolean = false, private val failConnect: Boolean = false) : ObdLink {
        val input = QueueInputStream()
        val written = ByteArrayOutputStream()
        val connectStarted = CountDownLatch(1)
        private val release = CountDownLatch(1)

        @Volatile
        var closed = false

        override val inputStream: InputStream get() = input
        override val outputStream get() = written

        override fun connect() {
            connectStarted.countDown()
            if (failConnect) throw IOException("refused")
            if (blockConnect) release.await(5, TimeUnit.SECONDS)
            if (closed) throw IOException("socket closed")
        }

        override fun close() {
            closed = true
            input.close()
            release.countDown()
        }
    }

    private class FakeTransport(
        var supported: Boolean = true,
        private val linkFactory: () -> FakeLink = { FakeLink() }
    ) : BluetoothTransport {
        val links = mutableListOf<FakeLink>()
        override val isSupported: Boolean get() = supported
        override fun pairedDevices() = listOf(DEVICE)
        override fun describe(address: String) = "bond=BONDED"
        override fun createLink(address: String): ObdLink = linkFactory().also { synchronized(links) { links.add(it) } }
        fun lastLink() = synchronized(links) { links.last() }
    }

    private companion object {
        val DEVICE = BluetoothDeviceModel("Wrx-mini2.1", "00:11:22:33:44:55")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    private fun source(transport: FakeTransport) = RealBluetoothDataSourceImpl(transport, scope, retryDelayMs = 0)

    private suspend fun RealBluetoothDataSourceImpl.state() = connectionState.first()

    @Test
    fun connect_success_reports_connected_and_frames_incoming_chunks() = runBlocking {
        val transport = FakeTransport()
        val src = source(transport)

        assertTrue(src.connect(DEVICE))
        assertEquals(ConnectionState.Connected(DEVICE.name, DEVICE.address, isMock = false), src.state())

        val response = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(2_000) { src.incomingDataStream.first() }
        }
        transport.lastLink().input.feed("41 0C ")
        transport.lastLink().input.feed("1A F8\r\r>")

        assertEquals("41 0C 1A F8\r\r>", response.await())
    }

    @Test
    fun sendCommand_writes_command_terminated_by_carriage_return() = runBlocking {
        val transport = FakeTransport()
        val src = source(transport)
        src.connect(DEVICE)

        assertTrue(src.sendCommand("010C"))

        assertEquals("010C\r", transport.lastLink().written.toString(Charsets.US_ASCII.name()))
    }

    @Test
    fun sendCommand_without_connection_returns_false() = runBlocking {
        assertFalse(source(FakeTransport()).sendCommand("010C"))
    }

    @Test
    fun user_disconnect_always_ends_disconnected_never_error() = runBlocking {
        // The old code could leave "Error: Data read error" behind; repeat to exercise the race.
        repeat(25) {
            val transport = FakeTransport()
            val src = source(transport)
            src.connect(DEVICE)

            src.disconnect()
            delay(20) // let the reader observe the closed link

            assertEquals(ConnectionState.Disconnected, src.state())
            assertTrue(transport.lastLink().closed)
            assertFalse(src.sendCommand("010C"))
        }
    }

    @Test
    fun adapter_closing_the_link_reports_an_error() = runBlocking {
        val transport = FakeTransport()
        val src = source(transport)
        src.connect(DEVICE)

        transport.lastLink().input.close() // remote end-of-stream

        val state = withTimeout(2_000) { src.connectionState.first { it is ConnectionState.Error } }
        assertEquals(ConnectionState.Error("OBD adapter closed the connection"), state)
    }

    @Test
    fun disconnect_during_blocking_connect_aborts_it() = runBlocking {
        val transport = FakeTransport { FakeLink(blockConnect = true) }
        val src = source(transport)

        val result = async(Dispatchers.IO) { src.connect(DEVICE) }
        withContext(Dispatchers.IO) {
            while (synchronized(transport.links) { transport.links.isEmpty() }) Thread.sleep(5)
            assertTrue(transport.lastLink().connectStarted.await(2, TimeUnit.SECONDS))
        }

        src.disconnect()

        assertFalse(result.await())
        delay(20)
        assertEquals(ConnectionState.Disconnected, src.state())
        assertTrue(transport.lastLink().closed)
    }

    @Test
    fun connect_failure_reports_an_error() = runBlocking {
        val src = source(FakeTransport { FakeLink(failConnect = true) })

        assertFalse(src.connect(DEVICE))

        val state = src.state()
        assertTrue(state is ConnectionState.Error && state.message.startsWith("Connection failed"))
    }

    @Test
    fun connect_failure_is_retried_and_the_error_lists_every_attempt() = runBlocking {
        val transport = FakeTransport { FakeLink(failConnect = true) }
        val src = source(transport)

        assertFalse(src.connect(DEVICE))

        assertEquals(3, transport.links.size)
        assertTrue(transport.links.all { it.closed })
        val message = (src.state() as ConnectionState.Error).message
        assertTrue(message, message.startsWith("Connection failed: refused [3 attempt(s): IOException after "))
        assertTrue(message, message.contains("; bond=BONDED]"))
        assertTrue(message, message.endsWith("may be in use by another app (e.g. Torque). Close it, then reconnect."))
    }

    @Test
    fun connect_succeeds_when_a_later_attempt_works() = runBlocking {
        var created = 0
        val transport = FakeTransport { FakeLink(failConnect = ++created < 3) }
        val src = source(transport)

        assertTrue(src.connect(DEVICE))

        assertEquals(3, transport.links.size)
        assertTrue(transport.links[0].closed && transport.links[1].closed)
        assertFalse(transport.links[2].closed)
        assertTrue(src.state() is ConnectionState.Connected)
    }

    @Test
    fun a_missing_permission_is_not_retried() = runBlocking {
        val transport = object : BluetoothTransport {
            var created = 0
            override val isSupported = true
            override fun pairedDevices() = listOf(DEVICE)
            override fun createLink(address: String): ObdLink {
                created++
                throw SecurityException("BLUETOOTH_CONNECT required")
            }
        }
        val src = RealBluetoothDataSourceImpl(transport, scope, retryDelayMs = 0)

        assertFalse(src.connect(DEVICE))

        assertEquals(1, transport.created)
        val message = (src.state() as ConnectionState.Error).message
        assertTrue(message, message.contains("1 attempt(s): SecurityException"))
        assertFalse(message, message.contains("another app"))
    }

    @Test
    fun unsupported_bluetooth_reports_an_error_without_creating_a_link() = runBlocking {
        val transport = FakeTransport(supported = false)
        val src = source(transport)

        assertFalse(src.connect(DEVICE))

        assertEquals(ConnectionState.Error("Bluetooth not supported on this device"), src.state())
        assertTrue(transport.links.isEmpty())
    }

    @Test
    fun reconnecting_closes_the_previous_link() = runBlocking {
        val transport = FakeTransport()
        val src = source(transport)
        src.connect(DEVICE)

        assertTrue(src.connect(DEVICE))

        assertTrue(transport.links[0].closed)
        assertFalse(transport.links[1].closed)
        assertTrue(src.state() is ConnectionState.Connected)
    }
}
