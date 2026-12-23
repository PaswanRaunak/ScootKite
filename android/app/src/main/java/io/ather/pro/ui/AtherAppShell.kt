package io.ather.pro.ui

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.outlined.*
import io.ather.pro.ui.motion.Motion
import io.ather.pro.ui.motion.rememberPressScale
import io.ather.pro.ui.theme.darkGlass
import io.ather.pro.ui.theme.glassBackdrop
import io.ather.pro.ui.theme.glassRim
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.ather.pro.ui.theme.themeGlassSurface
import io.ather.pro.data.auth.AuthSession
import io.ather.pro.domain.update.AppUpdateState
import io.ather.pro.domain.charging.ChargeLimitController
import io.ather.pro.domain.model.ScooterDashboardState
import io.ather.pro.domain.model.ScooterModel
import io.ather.pro.domain.monitoring.MonitoringState
import io.ather.pro.ble.BleDeviceUi
import io.ather.pro.ble.BleUiState
import io.ather.pro.ui.bluetooth.BluetoothScreen
import io.ather.pro.ui.components.ChargeEstimateCard
import io.ather.pro.ui.components.FreshnessLabel
import io.ather.pro.ui.update.AppUpdateBanner

private enum class Destination(val label: String, val title: String, val icon: ImageVector) {
    HOME("Home", "My scooter", Icons.Outlined.Home),
    CHARGING("Charge", "Charging", Icons.Outlined.Bolt),
    MAP("Map", "Map", Icons.Outlined.Map),
    BLUETOOTH("Link", "Bluetooth", Icons.Outlined.Bluetooth),
    SETTINGS("Settings", "Settings", Icons.Outlined.Settings)
}

@Composable
fun AtherAppShell(
    updateState: AppUpdateState,
    onCheckUpdate: () -> Unit,
    onOpenUpdate: () -> Unit,
    session: AuthSession,
    dashboard: ScooterDashboardState,
    chargeLimit: ChargeLimitController.Snapshot,
    monitoring: MonitoringState,
    ble: BleUiState,
    vehicleLink: io.ather.pro.ble.VehicleLinkController,
    onBleScan: () -> Unit,
    onBleStopScan: () -> Unit,
    onBleConnect: (BleDeviceUi) -> Unit,
    onBleDisconnect: () -> Unit,
    onBleClearLogs: () -> Unit,
    onBleRefreshAdapterState: () -> Unit = {},
    onMonitoringChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onModelChange: (ScooterModel) -> Unit,
    onArtworkColourChange: (String?) -> Unit,
    onTariffChange: (Double) -> Unit,
    onClearTrips: () -> Unit,
    onClearChargingSessions: () -> Unit,
    onPauseCharging: () -> Unit,
    onResumeCharging: () -> Unit,
    onClearRemoteChargingLatch: () -> Unit,
    onChargeLimitEnabledChange: (Boolean) -> Unit,
    onChargeLimitPercentChange: (Int, Int) -> Unit,
    onChargeLimitRetry: () -> Unit,
    onLogout: () -> Unit
) {
    var selected by rememberSaveable { mutableStateOf(Destination.HOME) }
    val stateHolder = rememberSaveableStateHolder()
    val colors = MaterialTheme.colorScheme
    val title = if (selected == Destination.HOME) dashboard.vehicleProfile?.displayName
        ?: selected.title else selected.title
    Box(Modifier.fillMaxSize().glassBackdrop().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 9.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = MaterialTheme.typography.headlineMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (selected == Destination.HOME) FreshnessLabel(dashboard)
                }
                val (press, scale) = rememberPressScale()
                IconButton(onClick = onRefresh, interactionSource = press,
                    modifier = scale.size(48.dp).themeGlassSurface(CircleShape)) {
                    Icon(Icons.Outlined.Refresh, "Refresh scooter data", tint = colors.primary)
                }
            }
            AppUpdateBanner(updateState, onOpenUpdate)
            // JWT sessions expire server-side with no refresh flow — warn while
            // there is still time to re-sign-in without losing live coverage.
            session.expiresAtEpochSec?.let { expSec ->
                val remainingSec = expSec - System.currentTimeMillis() / 1000L
                if (remainingSec in 0..(48L * 3600L)) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp)
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Filled.Warning, contentDescription = null,
                                modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.tertiary)
                            Column {
                                Text("Session expiring soon",
                                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    when {
                                        session.canRefresh && remainingSec < 3600L ->
                                            "Your sign-in expires within the hour — ScootKite renews it automatically before that."
                                        session.canRefresh ->
                                            "Your sign-in expires in about ${remainingSec / 3600L} h — ScootKite renews it automatically before that."
                                        remainingSec < 3600L ->
                                            "Your sign-in expires within the hour. Sign in again when it expires."
                                        else ->
                                            "Your sign-in expires in about ${remainingSec / 3600L} h. Sign in again when it expires."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        }
                    }
                }
            }
            val background = rememberGraphicsLayer()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                Box(Modifier.matchParentSize().drawWithContent {
                    if (Build.VERSION.SDK_INT >= 31) {
                        background.record { this@drawWithContent.drawContent() }
                        drawLayer(background)
                    } else drawContent()
                }) {
                    stateHolder.SaveableStateProvider(selected.name) {
                        when (selected) {
                            Destination.HOME -> AtherDashboardScreen(dashboard, chargeLimit,
                                onOpenCharging = { selected = Destination.CHARGING }, onOpenMap = { selected = Destination.MAP },
                                onClearTrips = onClearTrips)
                            Destination.CHARGING -> LazyColumn(contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 110.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                item { FreshnessLabel(dashboard) }
                                item { ChargeLimitCard(chargeLimit, dashboard, onChargeLimitEnabledChange, onChargeLimitPercentChange, onChargeLimitRetry) }
                                item { ChargeEstimateCard(dashboard, chargeLimit.percent) }
                                item { ChargingActions(dashboard.telemetry, dashboard.remoteChargingCommand,
                                    onPauseCharging, onResumeCharging, onRetryLatch = onClearRemoteChargingLatch) }
                                item { MonitoringCard(monitoring, chargeLimit.enabled, onMonitoringChange) }
                                item { ChargingHistoryCard(dashboard.chargingSessions, onClear = onClearChargingSessions) }
                            }
                            Destination.MAP -> LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                item { FreshnessLabel(dashboard) }
                                item { MapSection(gps = dashboard.telemetry?.gps, gpsUpdatedAt = dashboard.gpsUpdatedAt) }
                            }
                            Destination.BLUETOOTH -> BluetoothScreen(ble, vehicleLink, onBleScan, onBleStopScan, onBleConnect, onBleDisconnect, onBleClearLogs, onBleRefreshAdapterState)
                            Destination.SETTINGS -> SettingsScreen(session, dashboard, monitoring, chargeLimit.enabled,
                                updateState, onCheckUpdate, onOpenUpdate, onMonitoringChange, onModelChange,
                                onArtworkColourChange, onTariffChange, onLogout)
                        }
                    }
                }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(92.dp)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, colors.background))))
                NavigationGlass(selected, background, { selected = it }, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

private val dockInset = 10.dp

@Composable
private fun NavigationGlass(
    selected: Destination,
    background: GraphicsLayer,
    onSelect: (Destination) -> Unit,
    modifier: Modifier
) {
    val colors = MaterialTheme.colorScheme
    val dark = darkGlass
    val blur = Build.VERSION.SDK_INT >= 31
    val tint = if (dark) colors.surfaceContainer else colors.surfaceContainerLowest
    val destinations = Destination.entries
    val position by animateFloatAsState(selected.ordinal.toFloat(), Motion.standard(), label = "Selected tab")
    val bottom = Modifier.padding(horizontal = 12.dp).padding(bottom = dockInset)
    Box(modifier.then(bottom).widthIn(max = 490.dp).fillMaxWidth()
        .shadow(10.dp, CircleShape, ambientColor = colors.onBackground.copy(alpha = .12f),
            spotColor = colors.onSurface.copy(alpha = .24f))
        .clip(CircleShape).glassRim(CircleShape)) {
        // Sample just the area under the dock. Keep icons and labels outside the blur layer.
        if (blur) {
            Box(Modifier.matchParentSize().graphicsLayer {
                val radius = 13.dp.toPx()
                renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
            }.drawWithContent {
                translate((size.width - background.size.width) / 2f,
                    size.height + dockInset.toPx() - background.size.height) {
                    drawLayer(background)
                }
            })
        }
        BoxWithConstraints(Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(tint.copy(alpha = if (blur) .86f else .98f),
                tint.copy(alpha = if (blur) .80f else .94f))))
            .padding(5.dp)) {
            val width = maxWidth / destinations.size
            val compact = width < 59.dp || LocalDensity.current.fontScale > 1.18f
            val height = if (compact) 50.dp else 56.dp
            Box(Modifier.offset(x = width * position).width(width).height(height)
                .clip(CircleShape).background(colors.primary)
                .glassRim(CircleShape))
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                destinations.forEach { tab ->
                    val active = selected == tab
                    val (source, scale) = rememberPressScale()
                    val ink = if (active) colors.onPrimary else colors.onSurfaceVariant
                    Column(
                        Modifier.weight(1f).height(height).then(scale)
                            .selectable(active, interactionSource = source, indication = null,
                                role = Role.Tab, onClick = { onSelect(tab) }),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(tab.icon, if (compact) tab.title else null, Modifier.size(24.dp), tint = ink)
                        if (!compact) Text(tab.label, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            style = MaterialTheme.typography.labelSmall, color = ink, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}
