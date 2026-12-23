package io.ather.pro.ui.bluetooth

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothDisabled
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.ather.pro.ble.BleConnection
import io.ather.pro.ble.BleDeviceUi
import io.ather.pro.ble.BleUiState
import io.ather.pro.ble.BleVehicleProfile
import io.ather.pro.ble.QrPairing
import io.ather.pro.ble.VehicleLinkController
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Direct BLE link to a scooter-side peripheral: scan, connect, live values and
 * a raw packet log for mapping an undocumented scooter's GATT payloads.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BluetoothScreen(
    state: BleUiState,
    vehicleLink: VehicleLinkController,
    onScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (BleDeviceUi) -> Unit,
    onDisconnect: () -> Unit,
    onClearLogs: () -> Unit,
    onRefreshAdapterState: () -> Unit = {}
) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(hasBlePermissions(context)) }

    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        granted = hasBlePermissions(context)
        onRefreshAdapterState()
        onPauseOrDispose { }
    }

    var denied by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasBlePermissions(context)
        denied = !granted
        onRefreshAdapterState()
    }

    if (!granted && state.adapterPresent) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 18.dp,
            end = 18.dp, top = 18.dp, bottom = 104.dp)) {
            item {
                io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
                    val palette = MaterialTheme.colorScheme
                    Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.matchParentSize()) {
                                val radius = size.minDimension / 2f
                                for (i in 1..3) {
                                    val r = radius * (.40f + i * .19f)
                                    drawCircle(palette.primary.copy(alpha = .045f), r)
                                    drawCircle(palette.primary.copy(alpha = .11f), r,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                                }
                                drawCircle(palette.primary, 3.dp.toPx(), center +
                                    androidx.compose.ui.geometry.Offset(.58f * radius, -.52f * radius))
                                drawCircle(palette.primary, 2.dp.toPx(), center +
                                    androidx.compose.ui.geometry.Offset(-.90f * radius, .36f * radius))
                            }
                            Box(Modifier.size(74.dp).background(palette.primary, CircleShape),
                                contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.Bluetooth, null, Modifier.size(42.dp), tint = palette.onPrimary)
                            }
                        }
                        Text("Connect your scooter", style = MaterialTheme.typography.headlineSmall,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        Text(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                            "Allow nearby devices to scan for your scooter or pair with its QR code."
                        else "Android needs location permission to scan for nearby Bluetooth devices.",
                            style = MaterialTheme.typography.bodyLarge, color = palette.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        io.ather.pro.ui.motion.FilledActionButton(
                            onClick = { permissionLauncher.launch(requiredBlePermissions().toTypedArray()) },
                            modifier = Modifier.fillMaxWidth()) {
                            Text("Allow Bluetooth access")
                        }
                        if (denied) {
                            TextButton(onClick = {
                                context.startActivity(android.content.Intent(
                                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    android.net.Uri.fromParts("package", context.packageName, null)
                                ))
                            }) { Text("Open app settings") }
                        }
                    }
                }
            }
        }
        return
    }

    // --- QR pairing -----------------------------------------------------------
    var showScanner by remember { mutableStateOf(false) }
    var qrTarget by remember { mutableStateOf<QrPairing.Payload?>(null) }
    var qrNotice by remember { mutableStateOf<String?>(null) }
    var unknownPayload by remember { mutableStateOf<String?>(null) }
    val latestState by rememberUpdatedState(state)
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) showScanner = true
    }

    fun startQrPairing() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            showScanner = true
        } else {
            cameraLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun connectDash(device: BleDeviceUi) {
        onStopScan()
        if (state.connection == BleConnection.CONNECTED || state.connection == BleConnection.CONNECTING) onDisconnect()
        vehicleLink.connectDirect(device.address)
    }

    fun handleQrPayload(text: String) {
        val payload = QrPairing.parse(text)
        when {
            payload.token != null -> {
                vehicleLink.registerToken(payload.token)
                if (!vehicleLink.state.value.enabled) {
                    vehicleLink.setEnabled(true)
                }
                qrNotice = "Pairing code received. Searching for your scooter…"
            }
            payload.address != null -> {
                qrTarget = payload
                qrNotice = "Looking for ${payload.address}. If nothing appears, put the scooter into pairing mode."
            }
            payload.name != null -> {
                qrTarget = payload
                qrNotice = "Looking for a device named \"${payload.name}\"…"
            }
            else -> unknownPayload = payload.raw
        }
    }

    LaunchedEffect(qrTarget) {
        val target = qrTarget ?: return@LaunchedEffect
        onStopScan()
        onScan()
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            val match = latestState.devices.firstOrNull { device ->
                (target.address != null && device.address.equals(target.address, ignoreCase = true)) ||
                    (!target.name.isNullOrBlank() && device.name.equals(target.name, ignoreCase = true))
            }
            if (match != null) {
                qrNotice = "Pairing with ${match.name}…"
                connectDash(match)
                qrTarget = null
                return@LaunchedEffect
            }
            delay(400)
        }
        qrNotice = "No device matched the QR within 30 s. Try a manual scan and tap the scooter."
        qrTarget = null
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        qrNotice?.let { notice ->
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(notice, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { qrNotice = null }) { Text("Dismiss") }
                    }
                }
            }
        }
        item { VehicleLinkCard(vehicleLink) }

        item {
            io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(
                            when {
                                !state.adapterEnabled -> Icons.Default.BluetoothDisabled
                                state.connection == BleConnection.SCANNING -> Icons.AutoMirrored.Filled.BluetoothSearching
                                else -> Icons.Default.Bluetooth
                            },
                            contentDescription = null,
                            tint = if (state.connection == BleConnection.CONNECTED) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Column {
                            Text(
                                when {
                                    !state.adapterPresent -> "No Bluetooth on this device"
                                    !state.adapterEnabled -> "Bluetooth is turned off"
                                    state.connection == BleConnection.SCANNING -> "Scanning…"
                                    state.connection == BleConnection.CONNECTING -> "Connecting to ${state.connectingTo ?: "device"}…"
                                    state.connection == BleConnection.CONNECTED -> "Readings only"
                                    else -> "Bluetooth ready"
                                },
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                "Tap your scooter for calls and music, or scan its pairing QR code.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.connection == BleConnection.SCANNING) {
                            FilledTonalButton(onClick = onStopScan) { Text("Stop scan") }
                        } else {
                            Button(onClick = onScan, enabled = state.adapterEnabled) { Text(if (state.connection == BleConnection.CONNECTED) "Scan again" else "Scan nearby") }
                        }
                        OutlinedButton(onClick = ::startQrPairing, enabled = state.adapterEnabled) {
                            Icon(Icons.Filled.QrCode2, contentDescription = null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pair via QR")
                        }
                        if (state.connection == BleConnection.CONNECTED || state.connection == BleConnection.CONNECTING) {
                            OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
                        }
                    }
                }
            }
        }

        item {
            io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Live data", style = MaterialTheme.typography.titleMedium)
                    val snapshot = state.snapshot
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BleValue("Battery", snapshot.batteryPercent?.let { "$it%" } ?: "—")
                        BleValue("Speed", snapshot.speedKmh?.let { "${it.toInt()} km/h" } ?: "—")
                        BleValue("Odometer", snapshot.odoKm?.let { "%.1f km".format(it) } ?: "—")
                    }
                    Text(
                        if (snapshot.lastUpdated == 0L) "Connect a device to see live readings."
                        else "Updated ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(snapshot.lastUpdated))}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Text(
                if (state.devices.isEmpty()) "Nearby devices"
                else "Devices (${state.devices.size}) — tap to connect",
                style = MaterialTheme.typography.titleMedium
            )
        }

        items(state.devices, key = { it.address }) { device ->
            io.ather.pro.ui.theme.GlassCard(modifier = Modifier.fillMaxWidth().clickable { connectDash(device) }, shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(device.name, style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (device.scooterLike) {
                                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(50)) {
                                    Text("SCOOTER", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                                }
                            }
                        }
                        Text(device.address, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onConnect(device) }) {
                        Text("Data only", style = MaterialTheme.typography.labelSmall)
                    }
                    SignalBars(device.rssi)
                }
            }
        }

        item {
            io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Packet log", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = onClearLogs) { Text("Clear") }
                    }
                    Text(
                        "Recent Bluetooth messages appear here for troubleshooting.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.logs.isNotEmpty()) {
                        Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                state.logs.takeLast(30).forEach { line ->
                                    Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showScanner) {
        Box(Modifier.fillMaxSize()) {
            QrScanScreen(
                onDecoded = { text ->
                    showScanner = false
                    handleQrPayload(text)
                },
                onClose = { showScanner = false }
            )
        }
    }

    unknownPayload?.let { raw ->
        AlertDialog(
            onDismissRequest = { unknownPayload = null },
            title = { Text("Unrecognised QR") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("No pairing info was found in this QR. Copy the text below and share it so this format can be supported.")
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                        Text(raw, Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setPrimaryClip(ClipData.newPlainText("qr", raw))
                    unknownPayload = null
                }) { Text("Copy") }
            },
            dismissButton = {
                TextButton(onClick = { unknownPayload = null }) { Text("Close") }
            }
        )
    }
}

@Composable
private fun BleValue(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Three-bar signal meter; bars light up with proximity and turn green when strong. */
@Composable
private fun SignalBars(rssi: Int) {
    val colors = MaterialTheme.colorScheme
    val strength = when {
        rssi >= -70 -> 3
        rssi >= -85 -> 2
        else -> 1
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf(5, 9, 13).forEachIndexed { index, barHeight ->
                Box(Modifier.size(4.dp, barHeight.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (index < strength) colors.primary.copy(alpha = if (strength == 3) 1f else 0.55f)
                        else colors.surfaceContainerHighest))
            }
        }
        Text("$rssi", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
            modifier = Modifier.padding(start = 2.dp))
    }
}

private fun requiredBlePermissions(): List<String> =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
    else listOf(Manifest.permission.ACCESS_FINE_LOCATION)

private fun hasBlePermissions(context: Context): Boolean = requiredBlePermissions().all {
    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
}

/**
 * Vehicle BLE link (Ather "Blueberry" profile): scan for the vehicle beacon,
 * bond, connect as GATT client and stream call/media/navigation payloads to
 * the dash. Protocol and pairing flow mirror the reverse-engineered app.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VehicleLinkCard(controller: VehicleLinkController) {
    val context = LocalContext.current
    val link by controller.state.collectAsState()
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasBlePermissions(context)) controller.setEnabled(true)
    }

    var showOptions by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Vehicle link", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Show calls, music and navigation on your scooter’s dash.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = link.enabled, onCheckedChange = { on ->
                    if (on) {
                        val wanted = buildList {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                add(Manifest.permission.BLUETOOTH_CONNECT)
                                add(Manifest.permission.BLUETOOTH_SCAN)
                                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                            } else add(Manifest.permission.ACCESS_FINE_LOCATION)
                            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                        }.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                        if (wanted.isEmpty()) controller.setEnabled(true)
                        else permissionLauncher.launch(wanted.toTypedArray())
                    } else controller.setEnabled(false)
                })
            }

            // Status: colored dot + label; vehicle name on its own line so long
            // names never run into the status text.
            val (dotColor, dotPulsing, statusLabel) = when (link.link) {
                io.ather.pro.ble.VehicleLinkController.LinkStatus.CONNECTED ->
                    when {
                        link.needsPairing -> Triple(MaterialTheme.colorScheme.primary, false, "Pairing required")
                        link.dashReady -> Triple(MaterialTheme.colorScheme.secondary, false, "Dash connected")
                        link.lastError != null -> Triple(MaterialTheme.colorScheme.error, false, "Dash setup incomplete")
                        else -> Triple(MaterialTheme.colorScheme.primary, true, "Waiting for dash…")
                    }
                VehicleLinkController.LinkStatus.SCANNING -> Triple(MaterialTheme.colorScheme.primary, true, "Searching…")
                VehicleLinkController.LinkStatus.PAIRING -> Triple(MaterialTheme.colorScheme.primary, true, "Confirm Bluetooth pairing")
                VehicleLinkController.LinkStatus.CONNECTING -> Triple(MaterialTheme.colorScheme.primary, true, "Setting up dash…")
                io.ather.pro.ble.VehicleLinkController.LinkStatus.PROFILE_MISMATCH ->
                    Triple(MaterialTheme.colorScheme.error, false, "Try the scooter’s pairing QR code")
                io.ather.pro.ble.VehicleLinkController.LinkStatus.OFF ->
                    Triple(MaterialTheme.colorScheme.onSurfaceVariant, false, "Off")
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                io.ather.pro.ui.motion.StatusDot(color = dotColor, pulsing = dotPulsing)
                Text(statusLabel, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.weight(1f))
                androidx.compose.animation.AnimatedVisibility(visible = link.ignitionOn) {
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text("Ignition on", Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            val vehicleLabel = link.deviceName ?: link.deviceAddress
            AnimatedVisibility(
                visible = vehicleLabel != null,
                enter = fadeIn(io.ather.pro.ui.motion.Motion.standard()) + expandVertically(io.ather.pro.ui.motion.Motion.standard()),
                exit = fadeOut(io.ather.pro.ui.motion.Motion.standard()) + shrinkVertically(io.ather.pro.ui.motion.Motion.standard())
            ) {
                Text(vehicleLabel ?: "", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            if (link.enabled && link.link == VehicleLinkController.LinkStatus.CONNECTED &&
                !link.dashReady && !link.needsPairing && link.lastError != null) {
                TextButton(onClick = controller::pairConnectedDash) { Text("Retry dash setup") }
            }
            if (link.enabled) {
                DashAccess(controller, link)
            }
            androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            TextButton(onClick = { showOptions = !showOptions }, modifier = Modifier.fillMaxWidth()) {
                Text(if (showOptions) "Hide dash settings" else "Pairing and dash settings")
            }
            if (!showOptions) {
                Text(androidx.compose.ui.res.stringResource(io.ather.pro.R.string.independent_notice),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Pairing token  ${link.token}",
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("token", link.token))
                }) { Text("Copy") }
            }

            var manualToken by remember { mutableStateOf("") }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = manualToken,
                    onValueChange = { manualToken = it.take(32) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    label = { Text("Token from dash QR") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
                TextButton(enabled = manualToken.isNotBlank(), onClick = {
                    controller.registerToken(manualToken.trim())
                    if (!controller.state.value.enabled) controller.setEnabled(true)
                    manualToken = ""
                }) { Text("Use") }
            }

            io.ather.pro.ui.motion.SmoothSection(visible = link.lastError != null) {
                Text(link.lastError.orEmpty(), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }

            io.ather.pro.ui.motion.SmoothSection(visible = link.dashReady) {
                Text("Test pushes to the dash", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    io.ather.pro.ui.motion.TonalActionButton(onClick = controller::testCall) { Text("Test call") }
                    io.ather.pro.ui.motion.TonalActionButton(onClick = { controller.sendTbt("Turn left onto MG Road", BleVehicleProfile.TBT_TURN_LEFT, 180) }) { Text("Navigation") }
                    io.ather.pro.ui.motion.TonalActionButton(onClick = { controller.sendWhatsapp("Mom", "Ride safe!") }) { Text("WhatsApp") }
                }
            }

            val ctx = LocalContext.current
            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            // Doze kills BLE on many phones until the screen wakes — the real app
            // requests battery-optimization exemption for exactly this reason.
            val pm = ctx.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
            val batteryExempt = remember { mutableStateOf(pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true) }
            DisposableEffect(lifecycleOwner) {
                val batteryObs = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        batteryExempt.value = pm?.isIgnoringBatteryOptimizations(ctx.packageName) == true
                    }
                }
                lifecycleOwner.lifecycle.addObserver(batteryObs)
                onDispose { lifecycleOwner.lifecycle.removeObserver(batteryObs) }
            }
            if (!batteryExempt.value) {
                TextButton(onClick = {
                    runCatching {
                        ctx.startActivity(android.content.Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            android.net.Uri.parse("package:" + ctx.packageName)
                        ))
                    }
                }) { Text("Battery settings for the dash") }
            }

            // Auto-SMS when a call is rejected from the dash (original: endCallAndSendMessage).
            val smsPrefs = remember {
                ctx.getSharedPreferences(BleVehicleProfile.PREFS_FILE, android.content.Context.MODE_PRIVATE)
            }
            var smsOn by remember {
                mutableStateOf(smsPrefs.getBoolean(BleVehicleProfile.PREF_SMS_ON_REJECT, false))
            }
            var smsText by remember {
                mutableStateOf(smsPrefs.getString(BleVehicleProfile.PREF_SMS_TEMPLATE, BleVehicleProfile.DEFAULT_SMS_TEMPLATE)
                    ?: BleVehicleProfile.DEFAULT_SMS_TEMPLATE)
            }
            val smsPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                smsPrefs.edit().putBoolean(BleVehicleProfile.PREF_SMS_ON_REJECT, granted).apply()
                smsOn = granted
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Switch(checked = smsOn, onCheckedChange = { want ->
                    val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
                    if (want && !granted) smsPermLauncher.launch(Manifest.permission.SEND_SMS)
                    else { smsPrefs.edit().putBoolean(BleVehicleProfile.PREF_SMS_ON_REJECT, want).apply(); smsOn = want }
                })
                Text("Text callers when you decline on the dash", style = MaterialTheme.typography.bodyMedium)
            }
            if (smsOn) {
                OutlinedTextField(
                    value = smsText,
                    onValueChange = {
                        smsText = it
                        smsPrefs.edit().putString(BleVehicleProfile.PREF_SMS_TEMPLATE, it).apply()
                    },
                    label = { Text("Message sent to the caller") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = false
                )
            }

            if (link.logs.isNotEmpty()) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        link.logs.takeLast(20).forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DashAccess(controller: VehicleLinkController, link: VehicleLinkController.LinkUiState) {
    val context = LocalContext.current
    val permissions = remember {
        listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_CONTACTS)
    }
    fun missing() = permissions.filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }
    var needed by remember { mutableStateOf(missing()) }
    var notifications by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    fun refresh() {
        needed = missing()
        notifications = io.ather.pro.ble.WhatsAppNotificationListener.hasAccess(context)
        controller.refreshDashPermissions()
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refresh()
        denied = needed.isNotEmpty()
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        refresh()
        onPauseOrDispose { }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text("Calls and notifications", style = MaterialTheme.typography.titleSmall)
    if (link.needsPairing) {
        Text("Finish pairing with your scooter to enable dash controls and call details.",
            style = MaterialTheme.typography.bodySmall)
        FilledTonalButton(onClick = controller::pairConnectedDash) { Text("Pair scooter") }
    }
    val phone = Manifest.permission.READ_PHONE_STATE !in needed && Manifest.permission.ANSWER_PHONE_CALLS !in needed
    val contacts = Manifest.permission.READ_CONTACTS !in needed
    val colors = MaterialTheme.colorScheme
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("Phone" to phone, "Contacts" to contacts, "Notifications" to notifications).forEach { (name, enabled) ->
            Surface(shape = CircleShape,
                color = if (enabled) colors.primaryContainer else colors.surfaceVariant,
                contentColor = if (enabled) colors.onPrimaryContainer else colors.onSurfaceVariant) {
                Text("$name ${if (enabled) "on" else "off"}", Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    if (needed.isNotEmpty() || !notifications) {
        Text("Allow phone and contacts for calls and caller names. Notification access provides caller names, call buttons, WhatsApp previews and music controls.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (needed.isNotEmpty()) {
                FilledTonalButton(onClick = { ask.launch(needed.toTypedArray()) }) {
                    Text(if (phone) "Allow contacts" else "Allow calls and contacts")
                }
                if (denied) TextButton(onClick = {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", context.packageName, null)))
                }) { Text("App settings") }
            }
            if (!notifications) OutlinedButton(onClick = {
                context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }) { Text("Notification access") }
        }
    }
    if (notifications) {
        val prefs = remember { context.getSharedPreferences(BleVehicleProfile.PREFS_FILE, Context.MODE_PRIVATE) }
        val key = io.ather.pro.ble.WhatsAppNotificationListener.APP_ALERTS
        var alerts by remember { mutableStateOf(prefs.getBoolean(key, false)) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Other app alerts", style = MaterialTheme.typography.titleSmall)
                Text("Show just the app name on your dash.", style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
            }
            Switch(checked = alerts, onCheckedChange = {
                alerts = it
                prefs.edit().putBoolean(key, it).apply()
            })
        }
    }
    if (link.dashReady && !link.needsPairing) {
        if (phone && !link.callFeedActive) {
            TextButton(onClick = { refresh() }) { Text("Retry phone connection") }
        }
        Text(link.lastButton?.let { "Joystick • $it" } ?: "Joystick • Waiting for a button press",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Text(link.track.ifBlank { if (notifications) "Start music on your phone" else "Music controls" },
            maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
        if (link.artist.isNotBlank()) Text(link.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium)
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            IconButton(onClick = { controller.controlMusic(BleVehicleProfile.CMD_VOLUME_DOWN) }) {
                Icon(Icons.AutoMirrored.Filled.VolumeDown, "Volume down")
            }
            IconButton(onClick = { controller.controlMusic(BleVehicleProfile.CMD_MEDIA_PREVIOUS) }) {
                Icon(Icons.Default.SkipPrevious, "Previous track")
            }
            FilledIconButton(onClick = { controller.controlMusic(BleVehicleProfile.CMD_MEDIA_TOGGLE) }) {
                if (link.playing) Icon(Icons.Default.Pause, "Pause") else Icon(Icons.Default.PlayArrow, "Play")
            }
            IconButton(onClick = { controller.controlMusic(BleVehicleProfile.CMD_MEDIA_NEXT) }) {
                Icon(Icons.Default.SkipNext, "Next track")
            }
            IconButton(onClick = { controller.controlMusic(BleVehicleProfile.CMD_VOLUME_UP) }) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, "Volume up")
            }
        }
    }
}

