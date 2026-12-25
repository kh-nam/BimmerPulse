package com.bimmerpulse.data.probe

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * An ELM327-like adapter in a car with BMW ECUs. It keeps the addressing state, so a DID is only answered by the
 * ECU the adapter is really addressed to, and long answers only arrive completely if flow control is set up for
 * that ECU. Every reply starts with the echo. With a [replyScope] replies come a little later, otherwise at once.
 *
 * The vehicle speed (010D) is only answered with standard addressing and headers off. The engine ECU can also be
 * addressed physically (ATSH7E0, optionally ATCRA7E8); such a request is recorded with ecu "7E0".
 * With [answersPolling] it also serves the app's normal polling of Mode 01 values.
 */
class FakeBmwAdapter(private val replyScope: CoroutineScope? = null) : BluetoothDataSource {

    sealed interface Answer {
        data class Data(val bytes: List<Int>) : Answer
        data class Negative(val code: Int) : Answer

        /** "7F 22 78" and nothing after it. */
        data object Pending : Answer
        data object NoData : Answer

        /** No reply at all, the request times out. */
        data object Silent : Answer
    }

    /** One 22xxxx request; [ecu] is the ECU the adapter was addressed to, null for standard addressing. */
    data class Asked(val ecu: String?, val did: String)

    /** The addressing the adapter was in when a request reached it. */
    data class Addressing(
        val header: String,
        val extendedAddress: String,
        val receiveFilter: String,
        val headersOn: Boolean,
        val flowControlMode: String
    )

    /**
     * True: the engine ECU also answers the warm-up and Mode 01 values when addressed physically or by broadcast
     * with headers off, and [connect] brings a lost link back.
     */
    var answersPolling = false

    /** Engine speed reported for 010C; null = "NO DATA". Only with [answersPolling]. */
    var rpm: Int? = 800

    /** False: nobody answers requests addressed to 7E0, only broadcast works. Only with [answersPolling]. */
    var engineAnswersPhysically = true

    /** One entry per Mode 01 value request (not 0100). Only with [answersPolling]. */
    val polledWith = mutableListOf<Addressing>()

    /** How long a reply takes when there is a reply scope. */
    var replyDelayMs = 5L

    val sent = mutableListOf<String>()
    val asked = mutableListOf<Asked>()
    val askedDids: List<String> get() = asked.map { it.did }

    /** Keys are "<ecu> <did>" for BMW addressing and "<did>" for standard addressing. */
    val answers = mutableMapOf<String, Answer>()
    var defaultAnswer: Answer = Answer.NoData

    /** Fixed reply text per command instead of the normal one; null means no reply at all. */
    val overrides = mutableMapOf<String, String?>()

    /** Replies for the next 0100 requests (null = no reply); after that 0100 is answered normally. */
    val nextWarmUpReplies = ArrayDeque<String?>()

    /** Speed in km/h the car reports for 010D; null = it cannot be read ("NO DATA"). */
    var speed: Int? = 0

    /** One entry per 010D (not for [overrides]): true if it was sent with standard addressing and headers off. */
    val speedAskedPlain = mutableListOf<Boolean>()

    /** False = engine off: the adapter still works, but neither 0100, 010D nor any DID is answered. */
    var vehicleAnswers = true

    /** Runs for every DID request before its reply is made, so it can still change that reply. */
    var onAsked: ((Asked) -> Unit)? = null

    private var linkLost = false

    /** The Bluetooth link breaks: nothing can be sent any more and no reply arrives. */
    fun loseLink() {
        linkLost = true
        state.value = ConnectionState.Disconnected
    }

    fun reconnect() {
        linkLost = false
        state.value = ConnectionState.Connected("adapter", "00:00:00:00:00:01")
    }

    val state = MutableStateFlow<ConnectionState>(ConnectionState.Connected("adapter", "00:00:00:00:00:01"))

    private var headersOn = false
    private var header = DEFAULT_HEADER
    private var extendedAddress = ""
    private var receiveFilter = ""
    private var flowControlHeader = ""
    private var flowControlData = ""
    private var flowControlMode = "0"

    private val isStandardAddressing get() = header == DEFAULT_HEADER && extendedAddress.isEmpty() && receiveFilter.isEmpty()

    /** True if nothing of the BMW addressing is left. */
    val isBackToDefault get() = isStandardAddressing && !headersOn && flowControlMode == "0"

    private val isPhysicalEngineAddressing
        get() = header == PHYSICAL_ENGINE && extendedAddress.isEmpty() && (receiveFilter.isEmpty() || receiveFilter == "7E8")

    private val addressedEcu: String?
        get() = if (isPhysicalEngineAddressing) {
            PHYSICAL_ENGINE
        } else {
            extendedAddress.takeIf { headersOn && header == "6F1" && it.isNotEmpty() && receiveFilter == "6$it" }
        }

    private val data = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val connectionState: Flow<ConnectionState> = state.asStateFlow()
    override val incomingDataStream: Flow<String> = data.asSharedFlow()
    override fun getPairedDevices() = emptyList<BluetoothDeviceModel>()
    override suspend fun connect(device: BluetoothDeviceModel): Boolean {
        if (answersPolling) reconnect()
        return true
    }
    override suspend fun disconnect() {}

    override suspend fun sendCommand(command: String): Boolean {
        sent.add(command)
        if (linkLost) return false
        val body = if (command in overrides) {
            if (command.startsWith("22")) recordAsked(command)
            overrides[command]
        } else {
            normalReply(command)
        }
        if (body != null && !linkLost) {
            val reply = "$command\r$body\r\r>"
            if (replyScope == null) data.tryEmit(reply) else replyScope.launch { delay(replyDelayMs); data.emit(reply) }
        }
        return true
    }

    fun clearHistory() {
        sent.clear()
        asked.clear()
        speedAskedPlain.clear()
    }

    private fun recordAsked(command: String) {
        val ecu = if (isStandardAddressing) null else addressedEcu ?: "wrong addressing"
        val request = Asked(ecu, command.drop(2).take(4))
        asked.add(request)
        onAsked?.invoke(request)
    }

    private fun normalReply(command: String): String? = when {
        command == "ATZ" -> {
            headersOn = false
            header = DEFAULT_HEADER
            extendedAddress = ""
            receiveFilter = ""
            flowControlHeader = ""
            flowControlData = ""
            flowControlMode = "0"
            "ELM327 v2.1"
        }
        answersPolling && command.startsWith("01") -> polledReply(command)
        command == "0100" -> when {
            !vehicleAnswers -> "UNABLE TO CONNECT"
            nextWarmUpReplies.isNotEmpty() -> nextWarmUpReplies.removeFirst()
            !isStandardAddressing -> "NO DATA"
            headersOn -> "7E8 06 41 00 BE 3F A8 13"
            else -> "41 00 BE 3F A8 13"
        }
        command == "010D" -> speedReply()
        command.startsWith("22") -> {
            recordAsked(command)
            didReply(command.drop(2).take(4))
        }
        command.startsWith("ATH") -> ok { headersOn = command == "ATH1" }
        command.startsWith("ATSH") -> ok { header = command.removePrefix("ATSH") }
        command.startsWith("ATCEA") -> ok { extendedAddress = command.removePrefix("ATCEA") }
        command == "ATAR" -> ok { receiveFilter = "" }
        command.startsWith("ATCRA") -> ok { receiveFilter = command.removePrefix("ATCRA") }
        command.startsWith("ATFCSH") -> ok { flowControlHeader = command.removePrefix("ATFCSH") }
        command.startsWith("ATFCSD") -> ok { flowControlData = command.removePrefix("ATFCSD") }
        // As on a real ELM327: a user defined mode is refused until header and data are known.
        command == "ATFCSM1" && (flowControlHeader.isEmpty() || flowControlData.isEmpty()) -> "?"
        command.startsWith("ATFCSM") -> ok { flowControlMode = command.removePrefix("ATFCSM") }
        else -> "OK"
    }

    private fun polledReply(command: String): String? {
        if (command == "0100") {
            if (!vehicleAnswers) return "UNABLE TO CONNECT"
            if (nextWarmUpReplies.isNotEmpty()) return nextWarmUpReplies.removeFirst()
        } else {
            polledWith.add(Addressing(header, extendedAddress, receiveFilter, headersOn, flowControlMode))
        }
        if (isPhysicalEngineAddressing && !engineAnswersPhysically) return null
        val reachesEngine = isPhysicalEngineAddressing || isStandardAddressing
        if (!vehicleAnswers || !reachesEngine || headersOn) return "NO DATA"
        return when (command) {
            "0100" -> "41 00 BE 3F A8 13"
            "010C" -> rpm?.let { "41 0C ${hex(listOf((it * 4) shr 8, (it * 4) and 0xFF))}" } ?: "NO DATA"
            "010D" -> speed?.let { "41 0D ${hex(listOf(it))}" } ?: "NO DATA"
            else -> "41 ${command.drop(2)} 50"
        }
    }

    private fun speedReply(): String {
        val plain = isStandardAddressing && !headersOn
        speedAskedPlain.add(plain)
        val kmh = speed
        return if (plain && vehicleAnswers && kmh != null) "41 0D ${hex(listOf(kmh))}" else "NO DATA"
    }

    private fun ok(change: () -> Unit): String {
        change()
        return "OK"
    }

    private fun didReply(did: String): String? {
        val ecu = addressedEcu
        if (!vehicleAnswers) return "NO DATA"
        if (ecu == null && !isStandardAddressing) return "NO DATA"
        val answer = answers[if (ecu == null) did else "$ecu $did"] ?: defaultAnswer
        // Standard and physical addressing give plain replies, only BMW addressing gives header and frames.
        val plain = ecu == null || ecu == PHYSICAL_ENGINE
        val prefix = if (plain) "" else "6$ecu F1 "
        fun single(payload: String, length: Int) = if (plain) payload else "$prefix${hex(listOf(length))} $payload"
        return when (answer) {
            is Answer.Silent -> null
            is Answer.NoData -> "NO DATA"
            is Answer.Pending -> single("7F 22 78", 3)
            is Answer.Negative -> single("7F 22 ${hex(listOf(answer.code))}", 3)
            is Answer.Data -> {
                val payload = listOf(0x62) + did.chunked(2).map { it.toInt(16) } + answer.bytes
                if (ecu == null || plain || payload.size <= 6) {
                    single(hex(payload), payload.size)
                } else {
                    val frames = longAnswer(ecu, payload)
                    val flowControlWorks =
                        flowControlMode == "1" && flowControlHeader == "6F1" && flowControlData == "${ecu}300000"
                    (if (flowControlWorks) frames else frames.take(1)).joinToString("\r")
                }
            }
        }
    }

    companion object {
        private const val DEFAULT_HEADER = "7DF"
        private const val PHYSICAL_ENGINE = "7E0"

        fun hex(bytes: List<Int>) = bytes.joinToString(" ") { "%02X".format(it) }

        /** All lines of an answer that needs several frames; [payload] starts with 62, the last frame is padded. */
        fun longAnswer(ecu: String, payload: List<Int>): List<String> {
            val length = listOf(0x10 or (payload.size shr 8), payload.size and 0xFF)
            val first = "6$ecu F1 ${hex(length + payload.take(5))}"
            val rest = payload.drop(5).chunked(6).mapIndexed { i, chunk ->
                "6$ecu F1 ${hex(listOf(0x20 or ((i + 1) and 0xF)) + chunk + List(6 - chunk.size) { 0xFF })}"
            }
            return listOf(first) + rest
        }
    }
}
