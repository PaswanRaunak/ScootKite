package io.ather.pro.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Place
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.ather.pro.domain.charging.ChargeLimitController
import io.ather.pro.domain.model.ScooterDashboardState
import io.ather.pro.ui.components.*

/** Overview is presentation only; monitoring, persistence and widgets survive its disposal. */
@Composable
fun AtherDashboardScreen(
    dashboard: ScooterDashboardState,
    chargeLimit: ChargeLimitController.Snapshot,
    onOpenCharging: () -> Unit,
    onOpenMap: () -> Unit,
    onClearTrips: () -> Unit
) {
    var details by rememberSaveable { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 110.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
        dashboard.errorMessage?.let { error ->
            item { Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(error, Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall)
            } }
        }
        item { EnergySummaryCard(dashboard, chargeLimit) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                io.ather.pro.ui.motion.FilledActionButton(onClick = onOpenCharging, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Bolt, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Charge")
                }
                io.ather.pro.ui.motion.TonalActionButton(onClick = onOpenMap, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.Place, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Locate")
                }
            }
        }
        item { ModeRangeCard(dashboard) }
        item { SectionLabel("Insights") }
        item { RideInsightsCard(trips = dashboard.recentTrips,
            petrolPricePerLitre = dashboard.settings.petrolPricePerLitre) }
        item { SectionLabel("Battery") }
        item { BatteryHistoryCard(dashboard = dashboard, chargeLimitPercent = chargeLimit.percent.takeIf { chargeLimit.enabled }) }
        item { io.ather.pro.ui.motion.TextActionButton(onClick = { details = !details }, modifier = Modifier.fillMaxWidth()) {
            Text(if (details) "Hide details" else "Battery health & vehicle details", fontWeight = FontWeight.SemiBold)
        } }
        if (details) {
            item { SectionLabel("Health") }
            item { BatteryHealthCard(dashboard) }
            item { SectionLabel("Trips") }
            item {
                io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column { Text("Odometer", style = MaterialTheme.typography.labelMedium)
                            Text("${number(dashboard.telemetry?.odoKm, 1)} km", style = MaterialTheme.typography.titleLarge
                                .merge(io.ather.pro.ui.motion.TabularNumbers)) }
                        Column { Text("Fuel savings", style = MaterialTheme.typography.labelMedium)
                            Text("₹${number(dashboard.telemetry?.savingsInr)}", style = MaterialTheme.typography.titleLarge) }
                    }
                }
            }
            item { TripHistoryPanel(trips = dashboard.recentTrips, tariffRate = dashboard.settings.tariffRatePerKWh, onClear = onClearTrips) }
            item { SectionLabel("Maintenance") }
            item { MaintenanceCard(dashboard) }
            item { RiderCockpitCard(dashboard) }
            dashboard.telemetry?.let { telemetry ->
                item { ConnectivityMetaCard(telemetry) }
                if (telemetry.tpms?.hasPressure == true) item { TyreHealthCard(telemetry.tpms) }
            }
        }
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text, modifier = Modifier.padding(start = 4.dp, top = 6.dp),
        style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
}
