package io.ather.pro.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Schedule
import io.ather.pro.domain.charging.ChargeLimitController
import io.ather.pro.domain.charging.ChargingControl
import io.ather.pro.domain.model.ConnectionStatus
import io.ather.pro.domain.model.ScooterArtwork
import io.ather.pro.domain.model.ScooterDashboardState
import io.ather.pro.domain.range.PersonalizedEfficiency
import io.ather.pro.domain.range.RangeEstimator
import io.ather.pro.ui.visuals.ChargingGlow
import io.ather.pro.ui.visuals.chargingEdge
import io.ather.pro.ui.theme.GlassCard
import io.ather.pro.ui.theme.themeGlassSurface
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal fun number(value: Double?, decimals: Int = 0): String =
    value?.takeIf(Double::isFinite)?.let { String.format(Locale.getDefault(), "%.${decimals}f", it) } ?: "—"

/** Observed-ride efficiency over the last 30 days; null until real trips exist. */
private fun learnedEfficiency(state: ScooterDashboardState) =
    PersonalizedEfficiency.fromTrips(state.recentTrips, System.currentTimeMillis())

@Composable
fun FreshnessLabel(state: ScooterDashboardState, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.lastUpdated) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val readingAt = state.batteryReportedAt ?: state.telemetry?.sourceTimestampMs ?: state.batteryUpdatedAt ?: state.lastUpdated
    val age = readingAt?.let { ((now - it).coerceAtLeast(0) / 1000) }
    val fresh = state.connection == ConnectionStatus.CONNECTED && age != null && age < 60
    val text = when {
        fresh -> "Live · Updated ${age}s ago"
        age != null -> "Last received ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(readingAt!!))} · ${if (state.connection == ConnectionStatus.CONNECTED) "Waiting for scooter" else "Reconnecting"}"
        state.connection == ConnectionStatus.CONNECTING -> "Connecting to your scooter…"
        else -> "Waiting for scooter data · Tap refresh to retry"
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        // Apple: pulse communicates "working" — steady dot means settled/live.
        io.ather.pro.ui.motion.StatusDot(
            color = if (fresh) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            pulsing = !fresh && state.connection != ConnectionStatus.DISCONNECTED)
        Text(text, style = MaterialTheme.typography.bodySmall,
            color = if (fresh) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EnergySummaryCard(state: ScooterDashboardState, limit: ChargeLimitController.Snapshot) {
    val context = LocalContext.current
    val drawing = ScooterArtwork.drawing(state.modelForRange, state.settings.artworkColour ?: state.vehicleProfile?.colour)
    val drawingId = drawing?.let { context.resources.getIdentifier(it.drawable, "drawable", context.packageName) } ?: 0
    val supplied = drawing?.takeIf { drawingId != 0 }
    val soc = state.telemetry?.batterySoc?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val range = RangeEstimator.current(state.telemetry, state.modelForRange, learnedEfficiency(state))
    val charging = ChargingControl.isActivelyCharging(state.telemetry)
    val plugged = ChargingControl.isPluggedIn(state.telemetry)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val readingAt = state.batteryReportedAt ?: state.telemetry?.sourceTimestampMs ?: state.batteryUpdatedAt
    val fresh = state.connection == ConnectionStatus.CONNECTED && readingAt != null &&
        now - readingAt in 0L..120_000L
    val colors = MaterialTheme.colorScheme
    val accent = colors.primary
    val muted = colors.onSurfaceVariant
    val chargeAccent = if (colors.surface.luminance() > 0.5f) colors.secondary else ChargingGlow
    val status = when {
        charging && fresh -> "Charging"
        charging -> "Charging · saved"
        ChargingControl.isPaused(state.telemetry) -> "Paused"
        plugged -> "Charger connected"
        soc == null -> "Waiting for data"
        !fresh -> "Last known status"
        else -> friendlyStatus(state.telemetry?.chargingStatus) ?: "Ready to ride"
    }
    val shape = MaterialTheme.shapes.extraLarge
    GlassCard(Modifier.fillMaxWidth().chargingEdge(fresh && plugged, shape, chargeAccent, flowing = charging),
        shape = shape) {
        Column(Modifier.fillMaxWidth()) {
            if (supplied != null) {
                Box(Modifier.fillMaxWidth()) {
                    io.ather.pro.ui.visuals.ScooterStudio(
                        Modifier.widthIn(max = 530.dp).fillMaxWidth().aspectRatio(1.5f).align(Alignment.Center),
                        drawingId, "${state.modelForRange.displayName}, ${supplied.colourLabel}",
                        useScene = state.settings.artworkColour == null
                    )
                    Row(Modifier.padding(12.dp).themeGlassSurface(CircleShape)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (fresh && !charging) {
                            Box(Modifier.padding(end = 2.dp).size(7.dp).background(colors.primary, CircleShape))
                        }
                        if (charging) Icon(Icons.Default.Bolt, null, Modifier.size(15.dp), tint = chargeAccent)
                        Text(status, style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                EnergyBatteryVisual(soc, charging, fresh, limit.percent.takeIf { limit.enabled },
                    Modifier.align(Alignment.CenterHorizontally).size(142.dp))
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val readingStyle = if (androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.25f)
                    MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeroStat("Battery", Modifier.weight(1f)) {
                        Text(if (soc != null) "${number(soc)}%" else "—",
                            style = readingStyle, maxLines = 1)
                    }
                    VerticalDivider(Modifier.height(46.dp).align(Alignment.CenterVertically),
                        color = colors.outlineVariant.copy(alpha = .74f))
                    HeroStat("Range", Modifier.weight(1.1f)) {
                        Text("${number(range)} km", style = readingStyle, maxLines = 1)
                    }
                }
                if (soc != null) {
                    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(colors.outlineVariant)) {
                        val start = if (soc <= 15.0) colors.error else accent
                        val end = if (soc <= 15.0) colors.tertiary else ChargingGlow
                        Box(Modifier.fillMaxWidth((soc / 100.0).toFloat()).fillMaxHeight().clip(CircleShape)
                            .background(Brush.horizontalGradient(listOf(start, end))))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val odo = state.telemetry?.odoKm?.takeIf { it >= 0 }
                    Text(if (odo == null) "Odometer unavailable" else "${number(odo)} km total",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = muted)
                    Text(if (limit.enabled) "Limit ${limit.percent}%" else "No charge limit",
                        style = MaterialTheme.typography.bodySmall, color = muted)
                }
                if (charging && fresh) {
                    state.telemetry?.timeToFullChargeMin?.takeIf { it > 0.0 }?.let { minutes ->
                        Text("Full in about ${minutes.roundToInt()} min",
                            color = chargeAccent, style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (limit.enabled && limit.armed && limit.status == ChargeLimitController.Status.MONITORING) {
                    limit.estimate?.let { estimate ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Schedule, null, Modifier.size(14.dp), tint = muted)
                            Text("Est. pause ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(estimate.stopAtMs))} · Approximate",
                                style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ModeRangeCard(state: ScooterDashboardState) {
    val learned = PersonalizedEfficiency.fromTrips(state.recentTrips, System.currentTimeMillis())
    val ranges = RangeEstimator.modes(state.telemetry, state.modelForRange, learned)
    val colors = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Range by ride mode", style = MaterialTheme.typography.titleMedium)
            if (learned != null) {
                Text("Based on your rides, ${number(learned.whPerKm, 1)} Wh/km observed over ${number(learned.observedKm, 0)} km in ${learned.windowDays} days.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (ranges.isEmpty()) Text("Mode ranges appear when reported by your scooter.", style = MaterialTheme.typography.bodySmall)
            val longest = ranges.maxOfOrNull { it.km ?: 0.0 }?.coerceAtLeast(1.0) ?: 1.0
            ranges.forEach { mode ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.weight(.9f), verticalAlignment = Alignment.CenterVertically) {
                        if (mode.active) Icon(Icons.Default.Bolt, "Current mode", Modifier.size(16.dp), tint = colors.primary)
                        Text(mode.name, style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (mode.active) FontWeight.Bold else FontWeight.Normal)
                    }
                    Box(Modifier.weight(1.2f).height(7.dp).clip(CircleShape).background(colors.outlineVariant.copy(alpha = .5f))) {
                        Box(Modifier.fillMaxWidth(((mode.km ?: 0.0) / longest).toFloat().coerceIn(0f, 1f))
                            .fillMaxHeight().clip(CircleShape)
                            .background(if (mode.active) colors.primary else colors.onSurfaceVariant.copy(alpha = .66f)))
                    }
                    Text("${number(mode.km)} km", style = MaterialTheme.typography.titleSmall)
                }
            }
            if (ranges.isNotEmpty()) Text("Estimates vary with riding conditions.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun HeroStat(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall)
        content()
    }
}

/** Vehicle-reported charging states, worded for humans. */
private fun friendlyStatus(raw: String?): String? = when (raw?.trim()?.lowercase()) {
    null, "" -> null
    "initializing", "initialising", "init", "preparing" -> "Charge starting"
    "awaiting", "waiting" -> "Waiting to charge"
    "abnormal", "fault", "error" -> "Check charger"
    "completed", "complete" -> "Charge complete"
    else -> raw.replaceFirstChar { it.uppercase() }
}

@Composable
fun ChargeEstimateCard(state: ScooterDashboardState, target: Int) {
    val estimate = RangeEstimator.target(state.telemetry, target,
        state.settings.selectedModel.usableCapacityWh, state.settings.tariffRatePerKWh,
        state.modelForRange, learnedEfficiency(state))
    val colors = MaterialTheme.colorScheme
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (estimate == null) {
                Text("Charge to $target%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Waiting for a battery reading to estimate your charge.", style = MaterialTheme.typography.bodyMedium)
            } else {
                val soc = state.telemetry?.batterySoc ?: 0.0
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Charge to $target%", style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant)
                        Text("${number(soc)}% reported", style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold)
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${number(estimate.remainingPercent)}%", style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold, color = colors.primary)
                        Text("to go", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    }
                }
                LinearProgressIndicator(progress = { (soc / target.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)),
                    trackColor = colors.outlineVariant)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    EstimateValue("Energy", "${number(estimate.energyKWh, 2)} kWh")
                    EstimateValue("Cost", "₹${number(estimate.costInr, 1)}")
                    EstimateValue("Range at target", "${number(estimate.rangeAtTargetKm)} km")
                }
                if (state.telemetry?.charging == true && estimate.minutesToTarget != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Schedule, null, Modifier.size(14.dp), tint = colors.primary)
                        Text("About ${estimate.minutesToTarget.roundToInt()} min to target",
                            style = MaterialTheme.typography.labelMedium, color = colors.primary)
                    }
                }
                Text("Estimates use your scooter’s range and selected battery size. Cost excludes charging losses.",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EstimateValue(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}
