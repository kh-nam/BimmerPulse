package com.bimmerpulse.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bimmerpulse.domain.model.AlertKind
import com.bimmerpulse.domain.model.AlertLevel
import com.bimmerpulse.domain.model.DashboardAlert
import com.bimmerpulse.domain.model.DashboardAlerts
import com.bimmerpulse.domain.model.SensorMetrics
import com.bimmerpulse.domain.model.SensorType
import com.bimmerpulse.domain.model.StopReason
import java.util.Locale

/**
 * Live dashboard. Polling runs only while this screen is started (visible); [onBack] should stop it right away
 * (`viewModel.stop(immediately = true)`) so diagnostics can use the adapter.
 */
@Composable
fun DashboardScreen(viewModel: DashboardViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LifecycleStartEffect(viewModel) {
        viewModel.start()
        onStopOrDispose { viewModel.stop() }
    }

    DashboardContent(state = state, onRetry = viewModel::start, onBack = onBack)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardContent(state: DashboardUiState, onRetry: () -> Unit, onBack: () -> Unit) {
    val metrics = state.metrics
    val stale = state.status != DashboardStatus.Live
    fun level(sensor: SensorType) = DashboardAlerts.levelFor(state.alerts, sensor)

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Dashboard", fontWeight = FontWeight.Bold, color = Color.White)
                        if (state.isMock) {
                            Spacer(Modifier.width(8.dp))
                            Text("MOCK", fontSize = 11.sp, color = DashboardColors.warning)
                        }
                    }
                },
                actions = { StatusChip(state.status) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DashboardColors.background)
            )
        },
        containerColor = DashboardColors.background
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            StatusBanner(state.status, onRetry = onRetry, onBack = onBack)
            state.alerts.forEach { AlertCard(it, metrics) }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ArcGauge(
                    label = "Engine speed", value = metrics.rpm, valueText = metrics.rpm.format(0), unit = "rpm",
                    min = 0.0, max = 7_000.0, redlineFrom = 6_500.0, level = level(SensorType.RPM), stale = stale,
                    modifier = Modifier.weight(1f)
                )
                ArcGauge(
                    label = "Speed", value = metrics.speedKmh, valueText = metrics.speedKmh.format(0), unit = "km/h",
                    min = 0.0, max = 260.0, stale = stale, modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ArcGauge(
                    label = "Boost", value = metrics.boostBar, valueText = metrics.boostBar.format(2), unit = "bar",
                    min = -1.0, max = 1.5, stale = stale, modifier = Modifier.weight(1f)
                )
                ArcGauge(
                    label = "Coolant", value = metrics.coolantTempC, valueText = metrics.coolantTempC.format(0), unit = "°C",
                    min = 40.0, max = 130.0, redlineFrom = DashboardAlerts.COOLANT_WARNING_C,
                    level = level(SensorType.COOLANT_TEMP), stale = stale, modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ValueTile(
                    label = "Load", valueText = metrics.engineLoadPercent.format(0), unit = "%",
                    stale = stale, modifier = Modifier.weight(1f)
                )
                ValueTile(
                    label = "Fuel rail", valueText = metrics.fuelRailPressureBar.format(0), unit = "bar",
                    stale = stale, modifier = Modifier.weight(1f)
                )
                ValueTile(
                    label = "Battery", valueText = metrics.batteryVoltage.format(1), unit = "V",
                    level = level(SensorType.BATTERY_VOLTAGE), stale = stale, modifier = Modifier.weight(1f)
                )
            }
            Text(
                text = "Standard OBD-II values from the engine ECU. Boost = manifold minus barometric pressure.",
                color = DashboardColors.label,
                fontSize = 11.sp
            )
        }
    }
}

@Composable
private fun StatusChip(status: DashboardStatus) {
    val (text, color) = when (status) {
        DashboardStatus.Idle -> "Paused" to DashboardColors.label
        DashboardStatus.Starting -> "Starting" to DashboardColors.info
        DashboardStatus.Live -> "Live" to Color(0xFF4CAF50)
        DashboardStatus.Reconnecting -> "Reconnecting" to DashboardColors.warning
        is DashboardStatus.Stopped -> "Stopped" to DashboardColors.critical
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 12.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(text, color = Color.White, fontSize = 13.sp)
    }
}

/** Explains anything other than live data, with the action that helps. */
@Composable
private fun StatusBanner(status: DashboardStatus, onRetry: () -> Unit, onBack: () -> Unit) {
    val message = when (status) {
        DashboardStatus.Live, DashboardStatus.Idle -> return
        DashboardStatus.Starting -> "Initializing the adapter and waiting for the car (up to ~15 s)..."
        DashboardStatus.Reconnecting -> "Bluetooth connection lost. Reconnecting (up to 3 tries); values below are old."
        is DashboardStatus.Stopped -> when (status.reason) {
            StopReason.NO_RESPONSE -> "The car stopped answering (ignition off?), so polling stopped."
            StopReason.CONNECTION_LOST -> "The Bluetooth connection was lost and could not be restored."
            StopReason.SESSION_BUSY -> "A diagnostics task (recon, DID scan, command) is using the adapter. Wait for it, then retry."
        }
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = DashboardColors.card),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (status == DashboardStatus.Starting || status == DashboardStatus.Reconnecting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = DashboardColors.info)
                    Spacer(Modifier.width(10.dp))
                }
                Text(message, color = Color.White, fontSize = 14.sp)
            }
            if (status is DashboardStatus.Stopped) {
                Spacer(Modifier.size(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = DashboardColors.bmwBlue)) {
                        Text("Retry")
                    }
                    if (status.reason == StopReason.CONNECTION_LOST) {
                        OutlinedButton(onClick = onBack) { Text("Back to connection") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlertCard(alert: DashboardAlert, metrics: SensorMetrics) {
    val color = DashboardColors.forLevel(alert.level)
    Card(
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.18f)),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(color, CircleShape))
            Spacer(Modifier.width(10.dp))
            Text(alertText(alert, metrics), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

internal fun alertText(alert: DashboardAlert, metrics: SensorMetrics): String = when (alert.kind) {
    AlertKind.COOLANT_HOT ->
        if (alert.level == AlertLevel.CRITICAL) "Coolant very hot: ${metrics.coolantTempC.format(0)} °C - stop safely"
        else "Coolant hot: ${metrics.coolantTempC.format(0)} °C"
    AlertKind.ENGINE_COLD -> "Engine warming up (coolant ${metrics.coolantTempC.format(0)} °C) - go easy"
    AlertKind.HIGH_RPM_COLD_ENGINE -> "High RPM on a cold engine: ${metrics.rpm.format(0)} rpm"
    AlertKind.BATTERY_LOW -> "Battery voltage low: ${metrics.batteryVoltage.format(1)} V"
    AlertKind.BATTERY_HIGH -> "Battery voltage high: ${metrics.batteryVoltage.format(1)} V"
}

/** "--" until a value is known. */
internal fun Double?.format(decimals: Int): String =
    this?.let { String.format(Locale.US, "%.${decimals}f", it) } ?: "--"

@Preview(widthDp = 400, heightDp = 860)
@Composable
private fun DashboardLivePreview() {
    val metrics = SensorMetrics(
        rpm = 4_350.0, speedKmh = 96.0, coolantTempC = 55.0, batteryVoltage = 14.1, engineLoadPercent = 62.0,
        manifoldPressureKpa = 180.0, barometricPressureKpa = 101.0, fuelRailPressureKpa = 25_000.0
    )
    DashboardContent(
        state = DashboardUiState(
            status = DashboardStatus.Live, metrics = metrics, alerts = DashboardAlerts.evaluate(metrics), isMock = true
        ),
        onRetry = {}, onBack = {}
    )
}

@Preview(widthDp = 400, heightDp = 400)
@Composable
private fun DashboardStoppedPreview() {
    DashboardContent(
        state = DashboardUiState(status = DashboardStatus.Stopped(StopReason.NO_RESPONSE)),
        onRetry = {}, onBack = {}
    )
}
