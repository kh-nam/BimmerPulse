package com.bimmerpulse.car

import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.ui.dashboard.DashboardStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CarAutoRetryTest {

    private val stopped = DashboardStatus.Stopped(StopReason.NO_RESPONSE)
    private val notStopped = listOf(
        DashboardStatus.Idle,
        DashboardStatus.Starting,
        DashboardStatus.Live,
        DashboardStatus.Reconnecting
    )

    private val status = MutableStateFlow<DashboardStatus>(stopped)
    private val held = MutableStateFlow(true)
    private var retries = 0

    /** Starts the retrying in the background, so that its endless loop cannot keep the test running. */
    private fun TestScope.startRetrying(onRetry: () -> Unit = {}) {
        backgroundScope.launch {
            retryWhileStopped(status, held) {
                retries++
                onRetry()
            }
        }
        runCurrent()
    }

    /** Moves the virtual time forward, including the work due exactly at the end. */
    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.change(block: () -> Unit) {
        block()
        runCurrent()
    }

    // Requirement B1
    @Test
    fun `retries 10 seconds after the stop, not right away, for every stop reason`() = runTest {
        startRetrying()

        StopReason.values().forEach { reason ->
            change { status.value = DashboardStatus.Live }
            retries = 0

            change { status.value = DashboardStatus.Stopped(reason) }
            assertEquals("$reason: right away", 0, retries)
            pass(9_999)
            assertEquals("$reason: just before the interval", 0, retries)
            pass(1)
            assertEquals("$reason: after the interval", 1, retries)
        }
    }

    // Requirement B1
    @Test
    fun `keeps retrying every 10 seconds while the poll stays stopped`() = runTest {
        startRetrying()

        (1..5).forEach { round ->
            pass(9_999)
            assertEquals("before round $round", round - 1, retries)
            pass(1)
            assertEquals("round $round", round, retries)
        }
    }

    // Requirement B1
    @Test
    fun `uses the given interval`() = runTest {
        backgroundScope.launch { retryWhileStopped(status, held, intervalMs = 500) { retries++ } }
        runCurrent()

        pass(499)
        assertEquals(0, retries)
        pass(1)
        assertEquals(1, retries)
        pass(500)
        assertEquals(2, retries)
    }

    // Requirement B1b
    @Test
    fun `does not retry in any other status`() = runTest {
        status.value = DashboardStatus.Idle
        startRetrying()

        notStopped.forEach { other ->
            change { status.value = other }
            pass(60_000)
            assertEquals("$other", 0, retries)
        }
    }

    // Requirement B1b
    @Test
    fun `leaving the stopped status during the wait drops the pending retry`() = runTest {
        startRetrying()

        notStopped.forEach { other ->
            change { status.value = stopped }
            pass(9_000)

            change { status.value = other }
            pass(60_000)

            assertEquals("$other", 0, retries)
        }
    }

    // Requirement B1b
    @Test
    fun `a successful retry ends the retrying`() = runTest {
        startRetrying(onRetry = { status.value = DashboardStatus.Starting })
        pass(10_000)
        assertEquals(1, retries)

        pass(3_000)
        change { status.value = DashboardStatus.Live }
        pass(60_000)

        assertEquals(1, retries)
    }

    // Requirement B1b
    @Test
    fun `a later stop waits a full interval again`() = runTest {
        startRetrying()
        pass(9_000)
        change { status.value = DashboardStatus.Live }
        pass(5_000)

        change { status.value = stopped }
        pass(9_999)
        assertEquals(0, retries)
        pass(1)
        assertEquals(1, retries)
    }

    // Requirement B1b
    @Test
    fun `a retry that visibly starts and then stops is followed by another after a full interval`() = runTest {
        startRetrying(onRetry = { status.value = DashboardStatus.Starting })
        pass(10_000)
        assertEquals(1, retries)

        pass(4_000)
        change { status.value = stopped }
        pass(9_999)
        assertEquals(1, retries)
        pass(1)
        assertEquals(2, retries)
    }

    // Requirement B1c
    @Test
    fun `a retry that fails at once does not end the retrying`() = runTest {
        // Both changes happen before any collector runs, so the status flow only ever shows "stopped".
        startRetrying(onRetry = {
            status.value = DashboardStatus.Starting
            status.value = stopped
        })

        (1..4).forEach { round ->
            pass(10_000)
            assertEquals("round $round", round, retries)
        }
    }

    // Requirement B2
    @Test
    fun `does not retry while no car screen is shown`() = runTest {
        held.value = false
        startRetrying()

        pass(60_000)

        assertEquals(0, retries)
    }

    // Requirement B2
    @Test
    fun `the last screen going away during the wait drops the pending retry`() = runTest {
        startRetrying()
        pass(9_999)

        change { held.value = false }
        pass(60_000)

        assertEquals(0, retries)
    }

    // Requirement B2
    @Test
    fun `a screen shown again while still stopped resumes after a full interval`() = runTest {
        startRetrying()
        pass(9_000)
        change { held.value = false }
        pass(25_000)

        change { held.value = true }
        assertEquals("right away", 0, retries)
        pass(9_999)
        assertEquals("just before the interval", 0, retries)
        pass(1)
        assertEquals("after the interval", 1, retries)
        pass(10_000)
        assertEquals("keeps retrying", 2, retries)
    }
}
