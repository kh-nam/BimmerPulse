package com.bimmerpulse.ui.dashboard

import com.bimmerpulse.domain.model.BluetoothDeviceModel
import com.bimmerpulse.domain.model.ConnectionState
import com.bimmerpulse.domain.model.StopReason
import com.bimmerpulse.ui.dashboard.ConnectionAction.CANCEL
import com.bimmerpulse.ui.dashboard.ConnectionAction.CHANGE_ADAPTER
import com.bimmerpulse.ui.dashboard.ConnectionAction.CHOOSE_ADAPTER
import com.bimmerpulse.ui.dashboard.ConnectionAction.CONNECT
import com.bimmerpulse.ui.dashboard.ConnectionAction.DISCONNECT
import com.bimmerpulse.ui.dashboard.ConnectionAction.RETRY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionActionsTest {

    private val target = BluetoothDeviceModel("OBDII", "00:00:00:00:00:0A")

    private val disconnected = ConnectionState.Disconnected
    private val connecting = ConnectionState.Connecting(target.name)
    private val connected = ConnectionState.Connected(target.name, target.address)
    private val connectedMock = ConnectionState.Connected("mock-device", "00:00:00:00:00:01", isMock = true)
    private val error = ConnectionState.Error("Connection failed")

    /** Every dashboard status other than Reconnecting. */
    private val notReconnecting: List<DashboardStatus> = listOf(
        DashboardStatus.Idle,
        DashboardStatus.Starting,
        DashboardStatus.Live,
        DashboardStatus.Stopped(StopReason.NO_RESPONSE),
        DashboardStatus.Stopped(StopReason.CONNECTION_LOST),
        DashboardStatus.Stopped(StopReason.SESSION_BUSY)
    )

    private val allLinkStates: List<ConnectionState> = listOf(disconnected, connecting, connected, connectedMock, error)

    private val targets: List<BluetoothDeviceModel?> = listOf(target, null)

    // --- Requirement 5: chip menu ---

    @Test
    fun req5_connected_menuIsDisconnectThenChangeAdapter() {
        for (state in listOf(connected, connectedMock)) {
            for (status in notReconnecting) {
                for (retryTarget in targets) {
                    assertEquals(
                        "menu for $state / $status / target=$retryTarget",
                        listOf(DISCONNECT, CHANGE_ADAPTER),
                        chipMenuActions(state, status, retryTarget)
                    )
                }
            }
        }
    }

    @Test
    fun req5_dashboardReconnecting_menuIsDisconnectThenChangeAdapter_whateverTheLinkState() {
        for (state in allLinkStates) {
            assertEquals(
                "menu for $state while reconnecting",
                listOf(DISCONNECT, CHANGE_ADAPTER),
                chipMenuActions(state, DashboardStatus.Reconnecting, target)
            )
        }
    }

    @Test
    fun req5_dashboardReconnecting_withoutRetryTarget_stillOffersDisconnect() {
        // Assumption: "reconnecting, whatever the link state" takes precedence over "no target -> only Change".
        for (state in allLinkStates) {
            assertEquals(
                "menu for $state while reconnecting, no target",
                listOf(DISCONNECT, CHANGE_ADAPTER),
                chipMenuActions(state, DashboardStatus.Reconnecting, null)
            )
        }
    }

    @Test
    fun req5_connecting_menuIsCancelThenChangeAdapter() {
        for (status in notReconnecting) {
            for (retryTarget in targets) {
                assertEquals(
                    "menu while connecting / $status / target=$retryTarget",
                    listOf(CANCEL, CHANGE_ADAPTER),
                    chipMenuActions(connecting, status, retryTarget)
                )
            }
        }
    }

    @Test
    fun req5_disconnected_withRetryTarget_menuIsConnectThenChangeAdapter() {
        for (status in notReconnecting) {
            assertEquals(
                "menu for disconnected / $status",
                listOf(CONNECT, CHANGE_ADAPTER),
                chipMenuActions(disconnected, status, target)
            )
        }
    }

    @Test
    fun req5_error_withRetryTarget_menuIsRetryThenChangeAdapter() {
        for (status in notReconnecting) {
            assertEquals(
                "menu for error / $status",
                listOf(RETRY, CHANGE_ADAPTER),
                chipMenuActions(error, status, target)
            )
        }
    }

    @Test
    fun req5_notConnected_withoutRetryTarget_menuIsOnlyChangeAdapter() {
        for (state in listOf(disconnected, error)) {
            for (status in notReconnecting) {
                assertEquals(
                    "menu for $state / $status without target",
                    listOf(CHANGE_ADAPTER),
                    chipMenuActions(state, status, null)
                )
            }
        }
    }

    @Test
    fun req5_changeAdapter_isAlwaysTheLastItem() {
        val allStatuses = notReconnecting + DashboardStatus.Reconnecting
        for (state in allLinkStates) {
            for (status in allStatuses) {
                for (retryTarget in targets) {
                    val menu = chipMenuActions(state, status, retryTarget)
                    assertEquals("last item for $state / $status / target=$retryTarget", CHANGE_ADAPTER, menu.last())
                    assertEquals("Change appears once for $state / $status", 1, menu.count { it == CHANGE_ADAPTER })
                }
            }
        }
    }

    // --- Banner requirement 1: Connecting never shows a banner ---

    @Test
    fun bannerReq1_connecting_noConnectionBanner_regardlessOfStatus() {
        for (status in notReconnecting) {
            for (retryTarget in targets) {
                assertNull(
                    "banner while connecting / $status / target=$retryTarget",
                    connectionBannerActions(connecting, status, retryTarget)
                )
            }
        }
    }

    // --- Banner requirement 2: Error + a retry target -> RETRY only ---

    @Test
    fun bannerReq2_error_withRetryTarget_bannerIsOnlyRetry() {
        for (status in notReconnecting) {
            assertEquals(
                "banner for error / $status",
                listOf(RETRY),
                connectionBannerActions(error, status, target)
            )
        }
    }

    // --- Banner requirement 3: Disconnected + a retry target -> CONNECT only ---

    @Test
    fun bannerReq3_disconnected_withRetryTarget_bannerIsOnlyConnect() {
        for (status in notReconnecting) {
            assertEquals(
                "banner for disconnected / $status",
                listOf(CONNECT),
                connectionBannerActions(disconnected, status, target)
            )
        }
    }

    // --- Banner requirement 4: Disconnected or Error without a retry target -> CHOOSE_ADAPTER only ---

    @Test
    fun bannerReq4_notConnected_withoutRetryTarget_bannerIsOnlyChooseAdapter() {
        for (state in listOf(disconnected, error)) {
            for (status in notReconnecting) {
                assertEquals(
                    "banner for $state / $status without target",
                    listOf(CHOOSE_ADAPTER),
                    connectionBannerActions(state, status, null)
                )
            }
        }
    }

    // --- Banner requirement 5: Connected, or dashboard Reconnecting -> no banner, whatever the link state/target ---

    @Test
    fun bannerReq5_connected_noConnectionBanner() {
        for (state in listOf(connected, connectedMock)) {
            for (status in notReconnecting + DashboardStatus.Reconnecting) {
                for (retryTarget in targets) {
                    assertNull(
                        "banner for $state / $status / target=$retryTarget",
                        connectionBannerActions(state, status, retryTarget)
                    )
                }
            }
        }
    }

    @Test
    fun bannerReq5_dashboardReconnecting_noConnectionBanner_whateverTheLinkState() {
        for (state in allLinkStates) {
            for (retryTarget in targets) {
                assertNull(
                    "banner for $state while reconnecting / target=$retryTarget",
                    connectionBannerActions(state, DashboardStatus.Reconnecting, retryTarget)
                )
            }
        }
    }
}
