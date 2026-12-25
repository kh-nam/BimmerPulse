package com.bimmerpulse.data.trip

import com.bimmerpulse.data.session.ObdSession
import com.bimmerpulse.data.session.SessionUser
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionSettings
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.repository.BluetoothDataSource
import com.bimmerpulse.domain.repository.ConnectionSettingsRepository
import com.bimmerpulse.ui.connection.UserDisconnectFlag
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TripSessionTest {

    private val saved = BluetoothDeviceModel("OBDII", "00:00:00:00:00:0A")
    private val other = BluetoothDeviceModel("Vgate iCar Pro", "00:00:00:00:00:0B")

    private lateinit var real: FakeDataSource
    private lateinit var obdSession: ObdSession
    private lateinit var settings: FakeSettingsRepository
    private lateinit var flag: UserDisconnectFlag
    private var permission = true

    @Before
    fun setUp() {
        real = FakeDataSource()
        obdSession = ObdSession(real)
        settings = FakeSettingsRepository(ConnectionSettings(isMockMode = false, autoConnect = true, lastAdapter = saved))
        flag = UserDisconnectFlag()
        permission = true
    }

    // --- helpers ---

    private fun TestScope.newTrip(
        retryInitialDelayMs: Long = 2_000,
        retryMaxDelayMs: Long = 30_000,
        giveUpAfterMs: Long = 600_000,
        carGoneGraceMs: Long = 30_000
    ): TripSession {
        val trip = TripSession(
            session = obdSession,
            settings = settings,
            hasBluetoothPermission = { permission },
            userDisconnect = flag,
            scope = backgroundScope,
            retryInitialDelayMs = retryInitialDelayMs,
            retryMaxDelayMs = retryMaxDelayMs,
            giveUpAfterMs = giveUpAfterMs,
            carGoneGraceMs = carGoneGraceMs
        )
        runCurrent() // let it start observing settings and the link
        return trip
    }

    /** Moves virtual time to [ms] (absolute, from the test start) and runs what is due. */
    private fun TestScope.advanceTo(ms: Long) {
        require(ms >= currentTime) { "cannot go back from $currentTime to $ms" }
        if (ms > currentTime) advanceTimeBy(ms - currentTime)
        runCurrent()
    }

    private fun TestScope.appear(trip: TripSession) {
        trip.onCarAppeared()
        runCurrent()
    }

    private fun TestScope.disappear(trip: TripSession) {
        trip.onCarDisappeared()
        runCurrent()
    }

    private inline fun <reified T : TripStatus> assertStatus(trip: TripSession) {
        val status = trip.status.value
        assertTrue("expected ${T::class.simpleName}, was $status", status is T)
    }

    private fun assertInactive(trip: TripSession) {
        assertStatus<TripStatus.Inactive>(trip)
        assertFalse("isActive", trip.isActive)
    }

    private fun assertStatusNameContains(trip: TripSession, expected: String) {
        val name = when (val status = trip.status.value) {
            is TripStatus.Connecting -> status.adapterName
            is TripStatus.Connected -> status.adapterName
            is TripStatus.WaitingToRetry -> status.adapterName
            TripStatus.Inactive -> null
        }
        assertTrue("expected adapter name containing '$expected', was $name", name != null && name.contains(expected))
    }

    // --- Requirement 1: start conditions ---

    // Req 1
    @Test
    fun carAppears_allConditionsMet_connectsToTheSavedAdapter() = runTest {
        val trip = newTrip()

        appear(trip)

        assertEquals(listOf(saved), real.attempts)
        assertTrue(trip.isActive)
        assertStatus<TripStatus.Connected>(trip)
    }

    // Req 1
    @Test
    fun carAppears_autoConnectOff_doesNothing() = runTest {
        settings = FakeSettingsRepository(ConnectionSettings(isMockMode = false, autoConnect = false, lastAdapter = saved))
        val trip = newTrip()

        appear(trip)
        advanceTo(60_000)

        assertEquals(0, real.connectCalls)
        assertInactive(trip)
    }

    // Req 1
    @Test
    fun carAppears_mockMode_doesNothing() = runTest {
        settings = FakeSettingsRepository(ConnectionSettings(isMockMode = true, autoConnect = true, lastAdapter = saved))
        val trip = newTrip()

        appear(trip)
        advanceTo(60_000)

        assertEquals(0, real.connectCalls)
        assertInactive(trip)
    }

    // Req 1
    @Test
    fun carAppears_noSavedAdapter_doesNothing() = runTest {
        settings = FakeSettingsRepository(ConnectionSettings(isMockMode = false, autoConnect = true, lastAdapter = null))
        val trip = newTrip()

        appear(trip)
        advanceTo(60_000)

        assertEquals(0, real.connectCalls)
        assertInactive(trip)
    }

    // Req 1
    @Test
    fun carAppears_noBluetoothPermission_doesNothing() = runTest {
        permission = false
        val trip = newTrip()

        appear(trip)
        advanceTo(60_000)

        assertEquals(0, real.connectCalls)
        assertInactive(trip)
    }

    // Req 1
    @Test
    fun carAppears_userDisconnectFlagSet_doesNothing() = runTest {
        flag.isSet = true
        val trip = newTrip()

        appear(trip)
        advanceTo(60_000)

        assertEquals(0, real.connectCalls)
        assertInactive(trip)
    }

    // --- Requirement 2: one trip at a time ---

    // Req 2
    @Test
    fun carAppearsAgain_whileAttemptInProgress_noSecondAttempt() = runTest {
        real.holdConnect = true
        val trip = newTrip()
        appear(trip)

        appear(trip)

        assertEquals(1, real.connectCalls)
    }

    // Req 2
    @Test
    fun carAppearsAgain_whileWaitingToRetry_noExtraAttempt() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(500)

        appear(trip)
        advanceTo(1_500)

        assertEquals(1, real.connectCalls)
    }

    // --- Requirement 3: adopt an existing link ---

    // Req 3
    @Test
    fun carAppears_linkAlreadyConnected_adoptsItWithoutConnecting() = runTest {
        real.state.value = ConnectionState.Connected(saved.name, saved.address)
        val trip = newTrip()

        appear(trip)

        assertEquals(0, real.connectCalls)
        assertTrue(trip.isActive)
        assertStatus<TripStatus.Connected>(trip)
    }

    // Req 3
    @Test
    fun carAppears_linkAlreadyConnecting_adoptsItWithoutConnecting() = runTest {
        real.state.value = ConnectionState.Connecting(saved.name)
        val trip = newTrip()

        appear(trip)
        advanceTo(10_000)

        assertEquals(0, real.connectCalls)
        assertTrue(trip.isActive)
        assertStatus<TripStatus.Connecting>(trip)
    }

    // Req 3
    @Test
    fun adoptedLink_carGoneGracePasses_isDisconnected() = runTest {
        real.state.value = ConnectionState.Connected(saved.name, saved.address)
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)

        disappear(trip)
        advanceTo(31_000)

        assertEquals(1, real.disconnectCalls)
        assertInactive(trip)
    }

    // Req 3 (+7: an adopted attempt that fails is retried)
    @Test
    fun adoptedAttemptFails_tripRetries() = runTest {
        real.state.value = ConnectionState.Connecting(saved.name)
        val trip = newTrip()
        appear(trip)

        real.state.value = ConnectionState.Error("Connection failed")
        runCurrent()
        advanceTo(40_000)

        assertTrue("expected a retry, attempts = ${real.connectCalls}", real.connectCalls >= 1)
        assertTrue(trip.isActive)
    }

    // --- Requirement 4: single attempt owner ---

    // Req 4
    @Test
    fun ownAttemptInProgress_isAutoConnecting() = runTest {
        real.holdConnect = true
        val trip = newTrip()

        appear(trip)

        assertTrue(trip.isAutoConnecting)
    }

    // Req 4
    @Test
    fun waitingToRetry_isAutoConnecting() = runTest {
        real.connectFails = true
        val trip = newTrip()

        appear(trip)
        advanceTo(1_000)

        assertTrue(trip.isAutoConnecting)
    }

    // Req 4
    @Test
    fun connected_isNotAutoConnecting() = runTest {
        val trip = newTrip()

        appear(trip)

        assertTrue(trip.isActive)
        assertFalse(trip.isAutoConnecting)
    }

    // Req 4
    @Test
    fun noTrip_isNotAutoConnecting() = runTest {
        val trip = newTrip()

        assertFalse(trip.isAutoConnecting)
        assertFalse(trip.isActive)
    }

    // Req 4
    @Test
    fun linkConnectingByOthers_whileWaiting_tripStartsNoAttempt() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        assertEquals(1, real.connectCalls)
        advanceTo(1_000)

        real.state.value = ConnectionState.Connecting(saved.name) // someone else's attempt
        runCurrent()
        advanceTo(40_000)

        assertEquals(1, real.connectCalls)
    }

    // Req 4
    @Test
    fun linkConnectedByOthers_whileWaiting_tripStartsNoAttempt() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        assertEquals(1, real.connectCalls)
        advanceTo(1_000)

        real.state.value = ConnectionState.Connected(saved.name, saved.address)
        runCurrent()
        advanceTo(40_000)

        assertEquals(1, real.connectCalls)
        assertStatus<TripStatus.Connected>(trip)
    }

    // --- Requirement 5: the dashboard holds the session ---

    // Req 5
    @Test
    fun carAppears_whileDashboardHoldsSession_noAttempt() = runTest {
        assertTrue(obdSession.claim(SessionUser.DASHBOARD))
        val trip = newTrip()

        appear(trip)
        advanceTo(60_000)

        assertEquals(0, real.connectCalls)
    }

    // Req 5
    @Test
    fun dashboardReleasesSession_tripStartsAttempting() = runTest {
        assertTrue(obdSession.claim(SessionUser.DASHBOARD))
        val trip = newTrip()
        appear(trip)
        advanceTo(5_000)
        assertEquals(0, real.connectCalls)

        obdSession.release(SessionUser.DASHBOARD)
        runCurrent()
        advanceTo(36_000)

        assertTrue("expected an attempt after release, was ${real.connectCalls}", real.connectCalls >= 1)
    }

    // Req 5
    @Test
    fun whileRetrying_dashboardClaimsSession_retriesPause() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        assertEquals(1, real.connectCalls)
        advanceTo(1_000)

        assertTrue(obdSession.claim(SessionUser.DASHBOARD))
        advanceTo(60_000)

        assertEquals(1, real.connectCalls)
    }

    // Req 5
    @Test
    fun whileRetrying_dashboardReleasesSession_retriesResume() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(1_000)
        assertTrue(obdSession.claim(SessionUser.DASHBOARD))
        advanceTo(60_000)
        val before = real.connectCalls

        obdSession.release(SessionUser.DASHBOARD)
        runCurrent()
        advanceTo(91_000)

        assertTrue("expected attempts to resume, was $before then ${real.connectCalls}", real.connectCalls > before)
    }

    // --- Requirement 6: manual connect takes over ---

    // Req 6
    @Test
    fun manualConnect_whileWaiting_noRetryOfTheSavedAdapter() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(1_000)

        trip.onManualConnect(other)
        real.connect(other) // what the screen does next; fails
        runCurrent()
        advanceTo(60_000)

        assertEquals("only the first attempt goes to the saved adapter", 1, real.attempts.count { it == saved })
    }

    // Req 6
    @Test
    fun manualConnect_thenFailure_tripRetriesTheManualDevice() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(1_000)

        trip.onManualConnect(other)
        real.connect(other)
        runCurrent()
        advanceTo(60_000)

        val afterManual = real.attempts.drop(2)
        assertTrue("expected the trip to retry, attempts = ${real.attempts}", afterManual.isNotEmpty())
        assertTrue("expected retries of the manual device, attempts = ${real.attempts}", afterManual.all { it == other })
    }

    // Req 6
    @Test
    fun manualConnect_duringOwnAttempt_manualAttemptWins() = runTest {
        real.holdConnect = true
        val trip = newTrip()
        appear(trip)
        assertEquals(listOf(saved), real.attempts)

        trip.onManualConnect(other)
        backgroundScope.launch { real.connect(other) } // the screen's attempt
        runCurrent()
        real.finishConnect(success = true)
        runCurrent()
        advanceTo(60_000)

        assertEquals(listOf(saved, other), real.attempts)
        assertStatus<TripStatus.Connected>(trip)
        assertStatusNameContains(trip, "Vgate")
    }

    // Req 6 (+9: the manual device is also the one reconnected after a loss)
    @Test
    fun manualConnect_thenLinkLost_tripReconnectsTheManualDevice() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(1_000)
        trip.onManualConnect(other)
        real.connectFails = false
        real.connect(other)
        runCurrent()
        advanceTo(10_000)

        real.dropLink()
        runCurrent()
        advanceTo(50_000)

        val afterLoss = real.attempts.drop(2)
        assertTrue("expected a reconnect, attempts = ${real.attempts}", afterLoss.isNotEmpty())
        assertTrue("expected reconnects to the manual device, attempts = ${real.attempts}", afterLoss.all { it == other })
    }

    // --- Requirement 7: backoff ---

    // Req 7
    @Test
    fun failedAttempts_retryWithDoublingDelayCappedAtMax() = runTest {
        real.connectFails = true
        val trip = newTrip() // 2 s, doubling, max 30 s -> attempts at 0, 2, 6, 14, 30, 60, 90 s
        appear(trip)

        val checkpoints = listOf(
            1_900L to 1, 2_100L to 2,
            5_900L to 2, 6_100L to 3,
            13_900L to 3, 14_100L to 4,
            29_900L to 4, 30_100L to 5,
            59_900L to 5, 60_100L to 6,
            89_900L to 6, 90_100L to 7
        )
        for ((time, expected) in checkpoints) {
            advanceTo(time)
            assertEquals("attempts at $time ms", expected, real.connectCalls)
        }
    }

    // Req 7
    @Test
    fun failedAttempts_customDelays_areUsed() = runTest {
        real.connectFails = true
        val trip = newTrip(retryInitialDelayMs = 100, retryMaxDelayMs = 300) // attempts at 0, 100, 300, 600, 900
        appear(trip)

        val checkpoints = listOf(
            90L to 1, 110L to 2,
            290L to 2, 310L to 3,
            590L to 3, 610L to 4,
            890L to 4, 910L to 5
        )
        for ((time, expected) in checkpoints) {
            advanceTo(time)
            assertEquals("attempts at $time ms", expected, real.connectCalls)
        }
    }

    // Req 7
    @Test
    fun failedAttempt_statusIsWaitingToRetry() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)

        advanceTo(1_000)

        assertStatus<TripStatus.WaitingToRetry>(trip)
        assertTrue(trip.isActive)
    }

    // Req 7
    @Test
    fun retrySucceeds_isConnectedAndStopsRetrying() = runTest {
        real.failNext = 2
        val trip = newTrip() // attempts at 0 (fail), 2 (fail), 6 s (ok)
        appear(trip)

        advanceTo(6_100)
        assertStatus<TripStatus.Connected>(trip)
        advanceTo(120_000)

        assertEquals(3, real.connectCalls)
        assertStatus<TripStatus.Connected>(trip)
        assertTrue(trip.isActive)
    }

    // --- Requirement 8: give-up window ---

    // Req 8
    @Test
    fun giveUpWindowOver_tripEnds() = runTest {
        real.connectFails = true
        val trip = newTrip(giveUpAfterMs = 10_000) // attempts at 0, 2, 6 s; the next (14 s) is past the window
        appear(trip)
        advanceTo(7_000)
        assertTrue("precondition: the trip is still retrying inside the window", trip.isActive)

        advanceTo(10_500)

        assertInactive(trip)
    }

    // Req 8
    @Test
    fun giveUpWindowOver_noAttemptStartsAfterIt() = runTest {
        real.connectFails = true
        val trip = newTrip(giveUpAfterMs = 10_000)
        appear(trip)

        advanceTo(10_500)
        val atWindowEnd = real.connectCalls
        advanceTo(120_000)

        assertTrue("expected at least the attempts at 0, 2, 6 s, was $atWindowEnd", atWindowEnd >= 3)
        assertEquals(atWindowEnd, real.connectCalls)
    }

    // Req 8
    @Test
    fun linkLost_startsANewWindowAtTheMomentOfLoss() = runTest {
        val trip = newTrip(giveUpAfterMs = 10_000)
        appear(trip)
        assertStatus<TripStatus.Connected>(trip)
        advanceTo(100_000) // well past the first window

        real.connectFails = true
        real.dropLink()
        runCurrent()
        advanceTo(109_000)

        assertTrue("expected reconnect attempts after the loss, was ${real.connectCalls}", real.connectCalls >= 2)
        assertTrue("still within the new window", trip.isActive)
    }

    // Req 8
    @Test
    fun linkLost_newWindowOver_tripEnds() = runTest {
        val trip = newTrip(giveUpAfterMs = 10_000)
        appear(trip)
        advanceTo(100_000)
        assertStatus<TripStatus.Connected>(trip) // precondition

        real.connectFails = true
        real.dropLink()
        runCurrent()
        advanceTo(110_500)
        val atWindowEnd = real.connectCalls
        advanceTo(200_000)

        assertInactive(trip)
        assertEquals(atWindowEnd, real.connectCalls)
    }

    // --- Requirement 9: reconnect after a loss ---

    // Req 9
    @Test
    fun linkLost_tripReconnects() = runTest {
        val trip = newTrip()
        appear(trip)
        advanceTo(5_000)

        real.dropLink()
        runCurrent()
        advanceTo(7_100)

        assertEquals(listOf(saved, saved), real.attempts)
        assertStatus<TripStatus.Connected>(trip)
    }

    // Req 9
    @Test
    fun linkLost_reconnectFails_retriesWithBackoff() = runTest {
        val trip = newTrip()
        appear(trip)
        advanceTo(5_000)

        real.connectFails = true
        real.dropLink()
        runCurrent()
        advanceTo(40_000)

        assertTrue("expected several reconnect attempts, was ${real.connectCalls}", real.connectCalls >= 3)
        assertTrue(trip.isActive)
    }

    // Req 9 (+5)
    @Test
    fun linkLost_whileDashboardHoldsSession_noReconnectUntilReleased() = runTest {
        val trip = newTrip()
        appear(trip)
        assertTrue(obdSession.claim(SessionUser.DASHBOARD))
        advanceTo(5_000)

        real.dropLink()
        runCurrent()
        advanceTo(60_000)
        assertEquals(1, real.connectCalls)

        obdSession.release(SessionUser.DASHBOARD)
        runCurrent()
        advanceTo(91_000)

        assertEquals(2, real.connectCalls)
        assertStatus<TripStatus.Connected>(trip)
    }

    // --- Requirement 10: the car leaves ---

    // Req 10
    @Test
    fun carGone_withinGrace_nothingChanges() = runTest {
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)

        disappear(trip)
        advanceTo(20_000)

        assertEquals(0, real.disconnectCalls)
        assertTrue(trip.isActive)
        assertStatus<TripStatus.Connected>(trip)
    }

    // Req 10
    @Test
    fun carReturnsWithinGrace_tripContinues() = runTest {
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)
        advanceTo(1_000)
        disappear(trip)
        advanceTo(11_000)

        appear(trip)
        advanceTo(100_000)

        assertEquals(1, real.connectCalls)
        assertEquals(0, real.disconnectCalls)
        assertTrue(trip.isActive)
        assertStatus<TripStatus.Connected>(trip)
    }

    // Req 10
    @Test
    fun carReturnsWithinGrace_retryScheduleContinues() = runTest {
        real.connectFails = true
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip) // attempt at 0, next at 2 s
        advanceTo(500)
        disappear(trip)
        advanceTo(1_000)

        appear(trip)
        advanceTo(1_500)
        assertEquals("returning does not start an extra attempt", 1, real.connectCalls)
        advanceTo(2_100)

        assertEquals("the scheduled retry still happens", 2, real.connectCalls)
    }

    // Req 10
    @Test
    fun carGone_gracePasses_disconnectsAndEnds() = runTest {
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)

        disappear(trip)
        advanceTo(31_000)

        assertEquals(1, real.disconnectCalls)
        assertInactive(trip)
    }

    // Req 10
    @Test
    fun carGone_gracePasses_stopsRetrying() = runTest {
        real.connectFails = true
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)
        advanceTo(500)
        assertEquals("precondition: the trip made its first attempt", 1, real.connectCalls)

        disappear(trip)
        advanceTo(31_000)
        val atGraceEnd = real.connectCalls
        advanceTo(300_000)

        assertEquals(atGraceEnd, real.connectCalls)
        assertInactive(trip)
    }

    // Req 10
    @Test
    fun carGone_gracePasses_clearsUserDisconnectFlag_evenWithoutATrip() = runTest {
        flag.isSet = true
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)

        disappear(trip)
        advanceTo(20_000)
        assertTrue("not before the grace is over", flag.isSet)
        advanceTo(31_000)

        assertFalse(flag.isSet)
    }

    // Req 10 (+11)
    @Test
    fun carGone_gracePasses_clearsFlagSetByUserDisconnectDuringTheTrip() = runTest {
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)
        trip.onUserDisconnect()
        runCurrent()
        assertTrue(flag.isSet)

        disappear(trip)
        advanceTo(31_000)

        assertFalse(flag.isSet)
    }

    // --- Requirement 11: the user disconnects ---

    // Req 11
    @Test
    fun userDisconnect_setsFlagDisconnectsAndEnds() = runTest {
        val trip = newTrip()
        appear(trip)

        trip.onUserDisconnect()
        runCurrent()

        assertTrue(flag.isSet)
        assertEquals(1, real.disconnectCalls)
        assertInactive(trip)
    }

    // Req 11
    @Test
    fun userDisconnect_whileWaiting_stopsRetrying() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(500)

        trip.onUserDisconnect()
        runCurrent()
        advanceTo(120_000)

        assertEquals(1, real.connectCalls)
        assertInactive(trip)
    }

    // Req 11
    @Test
    fun userDisconnect_duringOwnAttempt_disconnectsAndEnds() = runTest {
        real.holdConnect = true
        val trip = newTrip()
        appear(trip)

        trip.onUserDisconnect()
        runCurrent()
        advanceTo(120_000)

        assertTrue(real.disconnectCalls >= 1)
        assertTrue(real.state.value is ConnectionState.Disconnected)
        assertEquals(1, real.connectCalls)
        assertInactive(trip)
    }

    // Req 11
    @Test
    fun userDisconnect_carAppearsAgainInTheSameTrip_noSession() = runTest {
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)
        trip.onUserDisconnect()
        runCurrent()
        advanceTo(1_000)
        disappear(trip)
        advanceTo(5_000)

        appear(trip) // back within the grace: same trip
        advanceTo(120_000)

        assertEquals(1, real.connectCalls)
        assertInactive(trip)
    }

    // --- Requirement 12: settings change during a trip ---

    // Req 12
    @Test
    fun autoConnectTurnedOff_whileRetrying_stopsAndEnds() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(500)

        settings.setAutoConnect(false)
        runCurrent()
        advanceTo(120_000)

        assertEquals(1, real.connectCalls)
        assertInactive(trip)
    }

    // Req 12
    @Test
    fun autoConnectTurnedOff_whileConnected_endsButKeepsTheLink() = runTest {
        val trip = newTrip()
        appear(trip)

        settings.setAutoConnect(false)
        runCurrent()

        assertInactive(trip)
        assertEquals(0, real.disconnectCalls)
        assertTrue(real.state.value is ConnectionState.Connected)
    }

    // Req 12
    @Test
    fun mockModeTurnedOn_endsTheTrip() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(500)

        settings.setMockMode(true)
        runCurrent()
        advanceTo(120_000)

        assertEquals(1, real.connectCalls)
        assertInactive(trip)
    }

    // --- Requirement 13: a new trip after the end ---

    // Req 13
    @Test
    fun afterGivingUp_nextCarAppearanceStartsANewTrip() = runTest {
        real.connectFails = true
        val trip = newTrip(giveUpAfterMs = 10_000)
        appear(trip)
        advanceTo(20_000)
        assertInactive(trip)
        val before = real.connectCalls

        real.connectFails = false
        appear(trip)

        assertEquals(before + 1, real.connectCalls)
        assertTrue(trip.isActive)
        assertStatus<TripStatus.Connected>(trip)
    }

    // Req 13
    @Test
    fun afterCarGoneGrace_nextCarAppearanceStartsANewTrip() = runTest {
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)
        disappear(trip)
        advanceTo(31_000)
        assertInactive(trip)

        appear(trip)

        assertEquals(2, real.connectCalls)
        assertTrue(trip.isActive)
    }

    // Req 13 (+10, 11)
    @Test
    fun afterUserDisconnectAndGrace_nextCarAppearanceStartsANewTrip() = runTest {
        val trip = newTrip(carGoneGraceMs = 30_000)
        appear(trip)
        trip.onUserDisconnect()
        runCurrent()
        disappear(trip)
        advanceTo(31_000)

        appear(trip)

        assertEquals(2, real.connectCalls)
        assertTrue(trip.isActive)
        assertStatus<TripStatus.Connected>(trip)
    }

    // --- Requirement 15: status ---

    // Req 15
    @Test
    fun status_isInactiveBeforeAnyTrip() = runTest {
        val trip = newTrip()

        assertStatus<TripStatus.Inactive>(trip)
    }

    // Req 15
    @Test
    fun status_duringAttempt_isConnectingWithTheAdapterName() = runTest {
        real.holdConnect = true
        val trip = newTrip()

        appear(trip)

        assertStatus<TripStatus.Connecting>(trip)
        assertStatusNameContains(trip, "OBDII")
    }

    // Req 15
    @Test
    fun status_whenLinked_isConnectedWithTheAdapterName() = runTest {
        val trip = newTrip()

        appear(trip)

        assertStatus<TripStatus.Connected>(trip)
        assertStatusNameContains(trip, "OBDII")
    }

    // Req 15
    @Test
    fun status_whileWaiting_isWaitingToRetryWithTheAdapterName() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)

        advanceTo(1_000)

        assertStatus<TripStatus.WaitingToRetry>(trip)
        assertStatusNameContains(trip, "OBDII")
    }

    // --- Part 1: no WaitingToRetry before the trip's own attempt ---

    /** Records every status value (StateFlow conflation would hide a short-lived one). */
    private fun TestScope.recordStatuses(trip: TripSession): List<TripStatus> {
        val seen = mutableListOf<TripStatus>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            trip.status.collect { seen.add(it) }
        }
        return seen
    }

    private fun List<TripStatus>.beforeFirstConnecting(): List<TripStatus> =
        takeWhile { it !is TripStatus.Connecting }

    private fun assertNoWaitingBeforeConnecting(seen: List<TripStatus>) {
        assertTrue("expected a Connecting status, statuses = $seen", seen.any { it is TripStatus.Connecting })
        assertFalse(
            "expected no WaitingToRetry before the first Connecting, statuses = $seen",
            seen.beforeFirstConnecting().any { it is TripStatus.WaitingToRetry }
        )
    }

    // R1-1
    @Test
    fun r1_1_ownFirstAttempt_statusIsConnectingWhileTheLinkIsStillDisconnected() = runTest {
        real.holdBeforeConnecting = true
        val trip = newTrip()
        val seen = recordStatuses(trip)

        appear(trip)

        assertEquals("precondition: the trip started its attempt", 1, real.connectCalls)
        assertTrue("precondition: the link has not switched yet", real.state.value is ConnectionState.Disconnected)
        assertStatus<TripStatus.Connecting>(trip)
        assertStatusNameContains(trip, "OBDII")
        assertNoWaitingBeforeConnecting(seen)
    }

    // R1-1
    @Test
    fun r1_1_ownRetry_statusIsConnectingWhileTheLinkStillShowsTheFailure() = runTest {
        real.connectFails = true
        val trip = newTrip() // attempts at 0 and 2 s
        appear(trip)
        advanceTo(1_000)
        assertStatus<TripStatus.WaitingToRetry>(trip) // precondition: really waiting

        real.holdBeforeConnecting = true
        advanceTo(2_100)

        assertEquals("precondition: the retry started", 2, real.connectCalls)
        assertTrue("precondition: the link has not switched yet", real.state.value is ConnectionState.Error)
        assertStatus<TripStatus.Connecting>(trip)
        assertStatusNameContains(trip, "OBDII")
    }

    // R1-1
    @Test
    fun r1_1_ownAttemptHeld_neverWaitingBeforeConnecting() = runTest {
        real.holdConnect = true
        val trip = newTrip()
        val seen = recordStatuses(trip)

        appear(trip)

        assertStatus<TripStatus.Connecting>(trip)
        assertNoWaitingBeforeConnecting(seen)
    }

    // R1-2
    @Test
    fun r1_2_carAppears_linkSlowToSwitch_statusesAreInactiveConnectingConnected() = runTest {
        real.holdBeforeConnecting = true
        val trip = newTrip()
        val seen = recordStatuses(trip)

        appear(trip)
        real.startConnecting()
        runCurrent()

        assertStatus<TripStatus.Connected>(trip)
        assertTrue("starts Inactive, statuses = $seen", seen.first() is TripStatus.Inactive)
        assertTrue("ends Connected, statuses = $seen", seen.last() is TripStatus.Connected)
        val connecting = seen.indexOfFirst { it is TripStatus.Connecting }
        val connected = seen.indexOfFirst { it is TripStatus.Connected }
        assertTrue("expected Connecting before Connected, statuses = $seen", connecting in 0 until connected)
        assertFalse("expected no WaitingToRetry at all, statuses = $seen", seen.any { it is TripStatus.WaitingToRetry })
    }

    // R1-2
    @Test
    fun r1_2_carAppears_statusesAreInactiveConnectingConnected() = runTest {
        val trip = newTrip()
        val seen = recordStatuses(trip)

        appear(trip)

        assertStatus<TripStatus.Connected>(trip)
        assertTrue("starts Inactive, statuses = $seen", seen.first() is TripStatus.Inactive)
        assertTrue("ends Connected, statuses = $seen", seen.last() is TripStatus.Connected)
        val connecting = seen.indexOfFirst { it is TripStatus.Connecting }
        val connected = seen.indexOfFirst { it is TripStatus.Connected }
        assertTrue("expected Connecting before Connected, statuses = $seen", connecting in 0 until connected)
        assertFalse("expected no WaitingToRetry at all, statuses = $seen", seen.any { it is TripStatus.WaitingToRetry })
    }

    // R1-2
    @Test
    fun r1_2_carAppears_attemptHeldThenSucceeds_neverWaiting() = runTest {
        real.holdConnect = true
        val trip = newTrip()
        val seen = recordStatuses(trip)

        appear(trip)
        real.finishConnect(success = true)
        runCurrent()

        assertStatus<TripStatus.Connected>(trip)
        assertTrue("expected Connecting, statuses = $seen", seen.any { it is TripStatus.Connecting })
        assertFalse("expected no WaitingToRetry at all, statuses = $seen", seen.any { it is TripStatus.WaitingToRetry })
    }

    // R1-3
    @Test
    fun r1_3_retryAfterManualConnect_statusIsConnectingWithTheNewName() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(1_000)
        trip.onManualConnect(other)
        real.connect(other) // what the screen does next; fails
        runCurrent()
        assertEquals(2, real.connectCalls) // precondition

        real.holdBeforeConnecting = true
        var time = currentTime
        while (real.connectCalls < 3 && time < 60_000) {
            time += 100
            advanceTo(time)
        }

        assertEquals("precondition: the trip retried", 3, real.connectCalls)
        assertEquals("precondition: the retry goes to the manual device", other, real.attempts.last())
        assertTrue("precondition: the link has not switched yet", real.state.value is ConnectionState.Error)
        assertStatus<TripStatus.Connecting>(trip)
        assertStatusNameContains(trip, "Vgate")
    }

    // R1-4
    @Test
    fun r1_4_failedAttempt_waitingComesOnlyAfterTheAttempt() = runTest {
        real.connectFails = true
        val trip = newTrip()
        val seen = recordStatuses(trip)

        appear(trip)
        advanceTo(1_000)

        assertStatus<TripStatus.WaitingToRetry>(trip)
        assertStatusNameContains(trip, "OBDII")
        assertNoWaitingBeforeConnecting(seen)
    }

    // R1-4
    @Test
    fun r1_4_dashboardHoldsSession_statusIsWaitingToRetry() = runTest {
        assertTrue(obdSession.claim(SessionUser.DASHBOARD))
        val trip = newTrip()

        appear(trip)
        advanceTo(5_000)

        assertEquals(0, real.connectCalls)
        assertStatus<TripStatus.WaitingToRetry>(trip)
        assertStatusNameContains(trip, "OBDII")
    }

    // R1-4
    @Test
    fun r1_4_dashboardClaimsSessionWhileRetrying_statusIsWaitingToRetry() = runTest {
        real.connectFails = true
        val trip = newTrip()
        appear(trip)
        advanceTo(1_000)

        assertTrue(obdSession.claim(SessionUser.DASHBOARD))
        advanceTo(60_000)

        assertEquals(1, real.connectCalls)
        assertStatus<TripStatus.WaitingToRetry>(trip)
    }

    // R1-4
    @Test
    fun r1_4_adoptingAnAttemptByOthers_statusIsConnectingAndNeverWaiting() = runTest {
        real.state.value = ConnectionState.Connecting(saved.name)
        val trip = newTrip()
        val seen = recordStatuses(trip)

        appear(trip)

        assertEquals(0, real.connectCalls)
        assertStatus<TripStatus.Connecting>(trip)
        assertFalse("expected no WaitingToRetry, statuses = $seen", seen.any { it is TripStatus.WaitingToRetry })
    }

    // --- fakes ---

    private class FakeSettingsRepository(initial: ConnectionSettings) : ConnectionSettingsRepository {
        var stored = initial
            private set
        private val emitted = MutableStateFlow<ConnectionSettings?>(initial)

        override val settings: Flow<ConnectionSettings> = emitted.filterNotNull()

        override suspend fun setMockMode(isMock: Boolean) = write { it.copy(isMockMode = isMock) }

        override suspend fun setAutoConnect(enabled: Boolean) = write { it.copy(autoConnect = enabled) }

        override suspend fun setKeepScreenOn(enabled: Boolean) = write { it.copy(keepScreenOn = enabled) }

        override suspend fun setRecordDrives(enabled: Boolean) = write { it.copy(recordDrives = enabled) }

        override suspend fun setLastAdapter(device: BluetoothDeviceModel) = write { it.copy(lastAdapter = device) }

        private fun write(change: (ConnectionSettings) -> ConnectionSettings) {
            stored = change(stored)
            emitted.value = stored
        }
    }

    private class FakeDataSource : BluetoothDataSource {
        val state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
        private val data = MutableSharedFlow<String>(extraBufferCapacity = 16)

        var connectCalls = 0
        var disconnectCalls = 0
        val attempts = mutableListOf<BluetoothDeviceModel>()

        /** Every attempt fails. */
        var connectFails = false

        /** The next N attempts fail, later ones succeed (unless [connectFails]). */
        var failNext = 0

        /** Keeps connect() in progress until [finishConnect], a newer connect() or disconnect(). */
        var holdConnect = false

        /**
         * Makes connect() wait, before it touches the connection state, until [startConnecting]
         * (a newer connect() or disconnect() aborts the wait). The link keeps its old state meanwhile.
         */
        var holdBeforeConnecting = false

        private var pending: CompletableDeferred<Boolean?>? = null
        private var gate: CompletableDeferred<Boolean>? = null

        fun finishConnect(success: Boolean) {
            pending?.complete(success)
        }

        /** Lets a connect() held by [holdBeforeConnecting] go on: the state becomes Connecting, and so on. */
        fun startConnecting() {
            val current = gate
            gate = null
            current?.complete(true)
        }

        /** The established link drops. */
        fun dropLink() {
            state.value = ConnectionState.Error("Link lost")
        }

        private fun abortPending() {
            pending?.complete(null)
            pending = null
            gate?.complete(false)
            gate = null
        }

        override val connectionState: Flow<ConnectionState> = state.asStateFlow()
        override val incomingDataStream: Flow<String> = data.asSharedFlow()

        override fun getPairedDevices(): List<BluetoothDeviceModel> = emptyList()

        override suspend fun connect(device: BluetoothDeviceModel): Boolean {
            connectCalls++
            attempts.add(device)
            abortPending()
            if (holdBeforeConnecting) {
                val go = CompletableDeferred<Boolean>()
                gate = go
                if (!go.await()) return false // aborted before it started: leave the state alone
            }
            state.value = ConnectionState.Connecting(device.name)
            var success = !connectFails && failNext <= 0
            if (failNext > 0) failNext--
            if (holdConnect) {
                val outcome = CompletableDeferred<Boolean?>()
                pending = outcome
                success = outcome.await() ?: return false // aborted: leave the state alone
                if (pending === outcome) pending = null
            }
            state.value = if (success) {
                ConnectionState.Connected(device.name, device.address)
            } else {
                ConnectionState.Error("Connection failed")
            }
            return success
        }

        override suspend fun disconnect() {
            disconnectCalls++
            abortPending()
            state.value = ConnectionState.Disconnected
        }

        override suspend fun sendCommand(command: String): Boolean = true
    }
}
