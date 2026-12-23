package io.ather.pro.ui

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import io.ather.pro.ble.BleUiState
import io.ather.pro.ble.VehicleLinkController
import io.ather.pro.data.auth.AuthSession
import io.ather.pro.domain.charging.ChargeLimitController
import io.ather.pro.domain.model.*
import io.ather.pro.domain.monitoring.MonitoringState
import io.ather.pro.domain.update.AppUpdateState
import io.ather.pro.ui.theme.AtherProTheme

/** Design-time fixtures only. No account storage, network requests or scooter commands. */
@Composable
@Preview
fun ScooterPreview() {
    val context = LocalContext.current
    val sample = remember {
        val now = System.currentTimeMillis()
        ScooterDashboardState(
            connection = ConnectionStatus.CONNECTED, batteryReportedAt = now, lastUpdated = now,
            vehicleProfile = VehicleProfile(modelType = "450x", colour = "Still White"),
            telemetry = ScooterTelemetry(
                batterySoc = 78.0, rangeKm = 84.0, odoKm = 3246.0, mode = "RIDE",
                charging = false, chargerConnected = false, vehicleState = "parked",
                modeRanges = mapOf("ECO" to ModeRange(98.0), "RIDE" to ModeRange(84.0),
                    "SPORT" to ModeRange(73.0), "WARP" to ModeRange(58.0))
            )
        )
    }
    AtherProTheme {
        Surface {
            AtherAppShell(
                updateState = AppUpdateState(), onCheckUpdate = {}, onOpenUpdate = {},
                session = AuthSession("", "", displayName = "My scooter"), dashboard = sample,
                chargeLimit = ChargeLimitController.Snapshot(enabled = true, percent = 85,
                    status = ChargeLimitController.Status.MONITORING),
                monitoring = MonitoringState(), ble = BleUiState(adapterPresent = true, adapterEnabled = true),
                vehicleLink = remember { VehicleLinkController(context.applicationContext) },
                onBleScan = {}, onBleStopScan = {}, onBleConnect = {}, onBleDisconnect = {},
                onBleClearLogs = {}, onMonitoringChange = {}, onRefresh = {}, onModelChange = {},
                onArtworkColourChange = {}, onTariffChange = {}, onClearTrips = {},
                onClearChargingSessions = {}, onPauseCharging = {}, onResumeCharging = {},
                onClearRemoteChargingLatch = {}, onChargeLimitEnabledChange = {},
                onChargeLimitPercentChange = { _, _ -> }, onChargeLimitRetry = {}, onLogout = {}
            )
        }
    }
}
