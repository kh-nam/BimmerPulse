package com.bimmerpulse.data.trip

import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import com.bimmerpulse.ui.connection.UserDisconnectFlag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * One trip: from the registered car (head unit) appearing until the trip ends. Keeps the real adapter
 * connected while the car is present. Platform-free: the companion device service feeds it the car events,
 * and the foreground service shows [status] as the notification.
 *
 * All waiting (retry backoff, give-up window, car-gone grace) is done with coroutine delays on [scope],
 * so tests drive it with virtual time. Not thread-safe: [scope] must run on one thread (the app uses Main),
 * and the public methods must be called from that thread.
 *
 * @param session the real adapter's session (never the mock one).
 * @param retryInitialDelayMs wait before the first retry; doubled after every further failure...
 * @param retryMaxDelayMs ...up to this.
 * @param giveUpAfterMs no attempt starts later than this after the trip started, or after the link was lost.
 * @param carGoneGraceMs the car must stay gone this long before the trip ends.
 */
class TripSession(
    private val session: ObdSession,
    private val settings: ConnectionSettingsRepository,
    private val hasBluetoothPermission: () -> Boolean,
    private val userDisconnect: UserDisconnectFlag,
    private val scope: CoroutineScope,
    private val retryInitialDelayMs: Long = 2_000,
    private val retryMaxDelayMs: Long = 30_000,
    private val giveUpAfterMs: Long = 600_000,
    private val carGoneGraceMs: Long = 30_000
) : TripSessionControl {

    private val source get() = session.source

    private val _status = MutableStateFlow<TripStatus>(TripStatus.Inactive)
    val status: StateFlow<TripStatus> = _status.asStateFlow()

    private var active = false

    /** The adapter the trip (re)connects: the saved one, or the one last picked by hand. */
    private var target: BluetoothDeviceModel? = null

    /** The last link state seen. */
    private var link: ConnectionState = ConnectionState.Disconnected

    /** The trip's own connect call is running. */
    private var ownAttempt = false

    /** Waiting before the next attempt (backoff, or for the dashboard to free the session). */
    private var waiting = false

    /** Checks the start conditions after the car appeared (needs the saved settings). */
    private var startJob: Job? = null

    /** Attempts and waits until the link is up; null/finished while connected. */
    private var connectJob: Job? = null

    /** Ends the current give-up window. */
    private var windowJob: Job? = null
    private var windowOver = false

    private var carGraceJob: Job? = null

    override val isActive: Boolean get() = active
    override val isAutoConnecting: Boolean get() = active && (ownAttempt || waiting)

    init {
        scope.launch { settings.settings.collect(::onSettings) }
        scope.launch { source.connectionState.collect(::onLink) }
    }

    /** The registered car's head unit connected (companion device appeared). */
    fun onCarAppeared() {
        carGraceJob?.cancel() // back within the grace: the same trip goes on
        carGraceJob = null
        if (active || startJob?.isActive == true) return
        startJob = scope.launch {
            val saved = settings.settings.first()
            if (!saved.autoConnect || saved.isMockMode || !hasBluetoothPermission() || userDisconnect.isSet) return@launch
            start(saved.lastAdapter ?: return@launch)
        }
    }

    /** The registered car's head unit disconnected (companion device disappeared). */
    fun onCarDisappeared() {
        carGraceJob?.cancel()
        carGraceJob = scope.launch {
            delay(carGoneGraceMs)
            carGraceJob = null
            startJob?.cancel()
            userDisconnect.isSet = false // the next trip may auto connect again
            if (active) end(disconnect = true)
        }
    }

    override fun onManualConnect(device: BluetoothDeviceModel) {
        if (!active) return
        target = device
        // The screen's attempt counts as the first one: wait, then retry the picked device unless it got through.
        startConnecting(attemptFirst = false)
    }

    /** Also the notification's Disconnect action: sets [userDisconnect], disconnects the adapter, ends the trip. */
    override fun onUserDisconnect() {
        userDisconnect.isSet = true
        startJob?.cancel()
        if (!active) return
        end(disconnect = true)
    }

    private suspend fun start(adapter: BluetoothDeviceModel) {
        active = true
        target = adapter
        // Already linked: adopt it. Otherwise connect (an attempt already in progress is adopted by the loop).
        if (currentLink() is ConnectionState.Connected) updateStatus() else startConnecting(attemptFirst = true)
    }

    /** Ends the trip; with [disconnect] also the link it made or adopted. */
    private fun end(disconnect: Boolean) {
        active = false
        waiting = false
        connectJob?.cancel()
        connectJob = null
        windowJob?.cancel()
        windowJob = null
        updateStatus()
        if (disconnect) scope.launch { source.disconnect() }
    }

    private fun onSettings(saved: ConnectionSettings) {
        if (active && (!saved.autoConnect || saved.isMockMode)) end(disconnect = false)
    }

    private fun onLink(state: ConnectionState) {
        link = state
        if (active) {
            when (state) {
                is ConnectionState.Connected -> if (!ownAttempt && connectJob?.isActive == true) {
                    stopConnecting() // someone else (the screen, the dashboard) got the link up
                }
                // A link that was up dropped (or an adopted attempt failed outside a connect run): new window.
                is ConnectionState.Error -> if (connectJob?.isActive != true) startConnecting(attemptFirst = true)
                else -> Unit
            }
        }
        updateStatus()
    }

    /** (Re)starts the attempt loop with a fresh give-up window. */
    private fun startConnecting(attemptFirst: Boolean) {
        connectJob?.cancel()
        windowJob?.cancel()
        ownAttempt = false
        windowOver = false
        windowJob = scope.launch {
            delay(giveUpAfterMs)
            windowOver = true
            // An attempt in progress may still finish; the loop ends the trip if it fails.
            if (!ownAttempt && link !is ConnectionState.Connecting && link !is ConnectionState.Connected) {
                end(disconnect = false)
            }
        }
        connectJob = scope.launch {
            if (connectUntilLinked(attemptFirst)) stopConnecting() else end(disconnect = false)
        }
    }

    private fun stopConnecting() {
        connectJob?.cancel()
        connectJob = null
        windowJob?.cancel()
        windowJob = null
        waiting = false
        ownAttempt = false
        updateStatus()
    }

    /** Returns true once the link is up, false when the give-up window is over. */
    private suspend fun connectUntilLinked(attemptFirst: Boolean): Boolean {
        var nextDelay = retryInitialDelayMs
        var attemptNow = attemptFirst
        while (true) {
            if (!attemptNow) {
                setWaiting(true)
                delay(nextDelay)
                nextDelay = (nextDelay * 2).coerceAtMost(retryMaxDelayMs)
            }
            attemptNow = false
            if (windowOver) return false

            if (currentLink() is ConnectionState.Connected) return true
            // The dashboard reconnects a lost link by itself while it holds the session.
            if (session.activeUser.value == SessionUser.DASHBOARD) {
                setWaiting(true)
                session.activeUser.first { it != SessionUser.DASHBOARD }
                if (windowOver) return false
            }
            when (currentLink()) {
                is ConnectionState.Connected -> return true
                is ConnectionState.Connecting -> {
                    // Someone else's attempt: adopt it instead of starting a competing one.
                    setWaiting(false)
                    val outcome = source.connectionState.first { it !is ConnectionState.Connecting }
                    if (outcome is ConnectionState.Connected) return true
                    if (windowOver) return false
                    continue // counts as a failed attempt
                }
                else -> Unit
            }

            val device = target ?: return false
            ownAttempt = true
            setWaiting(false)
            val connected = try {
                source.connect(device)
            } finally {
                ownAttempt = false
            }
            link = currentLink()
            if (connected) return true
            if (windowOver) return false
        }
    }

    private suspend fun currentLink(): ConnectionState = source.connectionState.first().also { link = it }

    private fun setWaiting(value: Boolean) {
        waiting = value
        updateStatus()
    }

    private fun updateStatus() {
        val name = target?.name.orEmpty()
        val current = link
        _status.value = when {
            !active -> TripStatus.Inactive
            waiting -> TripStatus.WaitingToRetry(name)
            // Own attempt: connecting from the start, even before the link reports it.
            ownAttempt -> TripStatus.Connecting(name)
            current is ConnectionState.Connected -> TripStatus.Connected(current.deviceName)
            current is ConnectionState.Connecting -> TripStatus.Connecting(current.deviceName)
            else -> TripStatus.WaitingToRetry(name)
        }
    }
}
