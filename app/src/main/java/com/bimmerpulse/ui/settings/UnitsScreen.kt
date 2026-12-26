package com.bimmerpulse.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bimmerpulse.domain.model.DistanceUnit
import com.bimmerpulse.domain.model.PressureUnit
import com.bimmerpulse.domain.model.SpeedUnit
import com.bimmerpulse.domain.model.TemperatureUnit
import com.bimmerpulse.domain.model.UnitSettings

private val DarkBackground = Color(0xFF121212)
private val CardBackground = Color(0xFF1E1E1E)
private val BmwBlue = Color(0xFF0066B1)

/** The units the values are shown in: one card per kind of value, with its choices to pick from. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnitsScreen(viewModel: UnitsViewModel, onBack: () -> Unit) {
    val units by viewModel.units.collectAsState()
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White)
                    }
                },
                title = { Text("Units", fontWeight = FontWeight.Bold, color = Color.White) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkBackground)
            )
        },
        containerColor = DarkBackground
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Used for the gauges, drive history and alerts. Recorded drives and exported files are not changed.",
                color = Color.Gray,
                fontSize = 13.sp
            )
            UnitCard("Pressure", PressureUnit.entries, units.pressure, { it.symbol }, viewModel::setPressure)
            UnitCard("Temperature", TemperatureUnit.entries, units.temperature, { it.symbol }, viewModel::setTemperature)
            UnitCard("Speed", SpeedUnit.entries, units.speed, { it.symbol }, viewModel::setSpeed)
            UnitCard("Distance", DistanceUnit.entries, units.distance, { it.symbol }, viewModel::setDistance)
        }
    }
}

/** The units in one line for the Settings row: "psi · °C · km/h · km". */
internal fun UnitSettings.summary(): String =
    listOf(pressure.symbol, temperature.symbol, speed.symbol, distance.symbol).joinToString(" · ")

@Composable
private fun <T> UnitCard(
    title: String,
    options: List<T>,
    selected: T,
    symbol: (T) -> String,
    onSelect: (T) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBackground),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            Text(
                title, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 16.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp)
            )
            options.forEach { option ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = option == selected, role = Role.RadioButton) { onSelect(option) }
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = option == selected,
                        onClick = null, // the whole row selects
                        colors = RadioButtonDefaults.colors(selectedColor = BmwBlue, unselectedColor = Color.Gray)
                    )
                    Text(symbol(option), color = Color.White, fontSize = 15.sp, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}
