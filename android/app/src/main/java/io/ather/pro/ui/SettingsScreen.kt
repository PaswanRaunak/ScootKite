package io.ather.pro.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.ElectricScooter
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Check
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import io.ather.pro.BuildConfig
import io.ather.pro.domain.update.AppUpdateState
import io.ather.pro.ui.update.AppUpdateCard
import io.ather.pro.data.auth.AuthSession
import io.ather.pro.domain.model.ScooterArtwork
import io.ather.pro.domain.model.ScooterDashboardState
import io.ather.pro.domain.model.ScooterModel
import io.ather.pro.domain.monitoring.MonitoringState
import io.ather.pro.ui.theme.GlassCard
import kotlinx.coroutines.delay

/** Fully masked preview — no token characters or its true length are shown; copy-only. */
private fun maskToken(token: String): String =
    if (token.isBlank()) "—" else "•••• •••• •••• ••••"

@Composable
internal fun MonitoringCard(state: MonitoringState, limitEnabled: Boolean, onChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val status = when {
        state.running -> "Charging monitor active" to colors.primary
        state.alwaysEnabled || limitEnabled -> "Checking while idle" to colors.tertiary
        else -> "Off" to colors.onSurfaceVariant
    }
    io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Charging monitor", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(7.dp).clip(CircleShape).background(status.second))
                        Text(status.first, style = MaterialTheme.typography.labelMedium, color = status.second)
                    }
                }
                Switch(checked = state.alwaysEnabled, onCheckedChange = onChange)
            }
            Text(if (state.alwaysEnabled) "Silent notification while charging. No ongoing notification when idle."
                else if (limitEnabled) "Your charge limit enables charging checks in the background."
                else "Enable automatic charge checks and widget updates after leaving the app.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            state.error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                TextButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                }) { Text("Notification settings") }
            }
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
            }) { Text("Battery settings") }
            Text("Android may delay the 15-minute idle checks. Open ScootKite when you plug in to start monitoring immediately.",
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun PreferenceChoice(
    name: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = MaterialTheme.shapes.small, color = androidx.compose.ui.graphics.Color.Transparent) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(color = colors.primaryContainer, shape = CircleShape) {
                Icon(icon, null, Modifier.padding(9.dp).size(22.dp), tint = colors.primary)
            }
            Column(Modifier.weight(1f)) {
                Text(name, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                Text(value, color = colors.onSurface, style = MaterialTheme.typography.titleMedium)
            }
            Icon(Icons.Outlined.KeyboardArrowDown, "Choose $name", tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SettingsScreen(
    session: AuthSession,
    dashboard: ScooterDashboardState,
    monitoring: MonitoringState,
    limitEnabled: Boolean,
    updateState: AppUpdateState,
    onCheckUpdate: () -> Unit,
    onOpenUpdate: () -> Unit,
    onMonitoringChange: (Boolean) -> Unit,
    onModelChange: (ScooterModel) -> Unit,
    onArtworkColourChange: (String?) -> Unit,
    onTariffChange: (Double) -> Unit,
    onLogout: () -> Unit
) {
    var modelMenu by remember { mutableStateOf(false) }
    var colourMenu by remember { mutableStateOf(false) }
    var rate by rememberSaveable(dashboard.settings.tariffRatePerKWh) { mutableStateOf(dashboard.settings.tariffRatePerKWh.toString()) }
    var signOut by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val parsedRate = rate.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val colors = MaterialTheme.colorScheme
    LazyColumn(contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 112.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { SectionLabel("My scooter") }
        item {
            io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box {
                        PreferenceChoice("Model", dashboard.settings.selectedModel.displayName, Icons.Outlined.ElectricScooter) {
                            modelMenu = true
                        }
                        DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false },
                            shape = MaterialTheme.shapes.medium, containerColor = colors.surface.copy(alpha = .97f)) {
                            ScooterModel.entries.forEach { model ->
                                DropdownMenuItem(text = { Text(model.displayName) },
                                    trailingIcon = { if (model == dashboard.settings.selectedModel)
                                        Icon(Icons.Outlined.Check, "Selected", tint = colors.primary) },
                                    onClick = { onModelChange(model); modelMenu = false })
                            }
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .55f))
                    Box {
                        PreferenceChoice("Artwork", dashboard.settings.artworkColour ?: "Coastal illustration", Icons.Outlined.Palette) {
                            colourMenu = true
                        }
                        DropdownMenu(expanded = colourMenu, onDismissRequest = { colourMenu = false },
                            shape = MaterialTheme.shapes.medium, containerColor = colors.surface.copy(alpha = .97f)) {
                            DropdownMenuItem(text = { Text("Coastal illustration") }, onClick = { onArtworkColourChange(null); colourMenu = false })
                            ScooterArtwork.colours(dashboard.settings.selectedModel).forEach { colour ->
                                DropdownMenuItem(text = { Text(colour.label) }, onClick = { onArtworkColourChange(colour.label); colourMenu = false })
                            }
                        }
                    }
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .55f))
                    Text("Charge estimates use this battery size and your electricity rate.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    OutlinedTextField(value = rate, onValueChange = { rate = it }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Electricity rate (₹/kWh)") }, shape = MaterialTheme.shapes.small, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        isError = parsedRate == null,
                        supportingText = if (parsedRate == null) { { Text("Enter a rate from 0 to 100") } } else null)
                    io.ather.pro.ui.motion.FilledActionButton(onClick = { parsedRate?.let(onTariffChange) }, modifier = Modifier.fillMaxWidth(),
                        enabled = parsedRate != null && parsedRate != dashboard.settings.tariffRatePerKWh) { Text("Save rate") }
                }
            }
        }
        item { SectionLabel("Background activity") }
        item { MonitoringCard(monitoring, limitEnabled, onMonitoringChange) }
        item { SectionLabel("ScootKite") }
        item { AppUpdateCard(updateState, onCheckUpdate, onOpenUpdate) }
        if (BuildConfig.SUPPORT_UPI_ID.isNotBlank()) item { ProjectSupportCard() }
        item { SectionLabel("Account") }
        item {
            io.ather.pro.ui.theme.GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(session.displayName?.takeIf(String::isNotBlank) ?: "Your ScootKite account",
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    // JWT sessions expire server-side; show how long this one has left.
                    session.expiresAtEpochSec?.let { expSec ->
                        val remainingSec = expSec - System.currentTimeMillis() / 1000L
                        val (stateLabel, stateColor) = when {
                            remainingSec <= 0 -> "expired" to colors.error
                            remainingSec < 24L * 3600L -> "expires today" to colors.error
                            remainingSec < 7L * 86_400L -> "expires in ${remainingSec / 86_400L} d" to colors.tertiary
                            else -> "valid" to colors.primary
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(stateColor))
                            val expiryText = java.text.SimpleDateFormat("EEE, d MMM · h:mm a", java.util.Locale.getDefault())
                                .format(java.util.Date(expSec * 1000L))
                            Text("Session $stateLabel · valid until $expiryText",
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        }
                    }
                    // Copyable token: lets the user restore access via the login
                    // screen's "Session token" field without spending an OTP.
                    var tokenCopied by remember { mutableStateOf(false) }
                    LaunchedEffect(tokenCopied) {
                        if (tokenCopied) { delay(2000); tokenCopied = false }
                    }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("SESSION TOKEN", style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant, letterSpacing = 1.sp)
                        Text(maskToken(session.token),
                            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                            color = colors.onSurface)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                clipboard.setPrimaryClip(ClipData.newPlainText("ScootKite session token", session.token))
                                tokenCopied = true
                            }) { Text(if (tokenCopied) "Copied ✓" else "Copy token") }
                            Text("bearer — keep private", style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant)
                        }
                        // Refresh token: the long-lived credential. Pasting it into the
                        // sign-in screen's Advanced options restores access without an OTP.
                        session.refreshToken?.takeIf(String::isNotBlank)?.let { refreshToken ->
                            var refreshCopied by remember { mutableStateOf(false) }
                            LaunchedEffect(refreshCopied) {
                                if (refreshCopied) { delay(2000); refreshCopied = false }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                TextButton(onClick = {
                                    clipboard.setPrimaryClip(ClipData.newPlainText("ScootKite refresh token", refreshToken))
                                    refreshCopied = true
                                }) { Text(if (refreshCopied) "Copied ✓" else "Copy refresh token") }
                                Text("renews your session — keep private", style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant)
                            }
                        }
                        Text("Paste into “Session JWT or refresh token” under Advanced options on the sign-in screen to restore access without an OTP. The refresh token keeps renewing your session automatically. Signing out clears both from this phone.",
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text("Your sign-in stays on this phone when you update ScootKite.",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    OutlinedButton(onClick = { signOut = true },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error)) {
                        Text("Sign out")
                    }
                    Text(androidx.compose.ui.res.stringResource(io.ather.pro.R.string.independent_notice),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    Text("ScootKite ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant)
                }
            }
        }
    }
    if (signOut) AlertDialog(onDismissRequest = { signOut = false }, title = { Text("Sign out of ScootKite?") },
        text = { Text("Monitoring will stop. You’ll need an OTP to sign in again.") },
        confirmButton = { TextButton(onClick = { signOut = false; onLogout() }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { signOut = false }) { Text("Cancel") } })
}
