package io.ather.pro.ui.auth

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.CircleShape
import io.ather.pro.ui.theme.*
import io.ather.pro.ui.visuals.ScooterStudio
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.ather.pro.data.auth.AuthSession
import io.ather.pro.data.auth.AuthStep
import io.ather.pro.data.auth.AuthUiState
import io.ather.pro.data.auth.DiscoveredScooter
import io.ather.pro.data.auth.OtpError
import io.ather.pro.data.auth.PhoneNumbers
import kotlinx.coroutines.delay

@Composable
fun AuthScreen(
    state: AuthUiState,
    expiredSession: AuthSession? = null,
    onPhoneChanged: (String) -> Unit,
    onCountryChanged: (String) -> Unit,
    onOtpChanged: (String) -> Unit,
    onRequestOtp: () -> Unit,
    onSignInWithToken: (String) -> Unit,
    onVerifyOtp: () -> Unit,
    onSelectScooter: (DiscoveredScooter) -> Unit,
    onRetryScooters: () -> Unit,
    onBluetooth: () -> Unit,
    onBackToPhone: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val problem = state.otpError
    val blocked = problem == OtpError.APP_VERIFICATION || problem == OtpError.VERSION
    val context = LocalContext.current
    val scroll = rememberScrollState()
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val title = when {
        blocked -> "Sign-in unavailable"
        state.step == AuthStep.PHONE -> "Sign in with phone"
        state.step == AuthStep.OTP -> "Check your SMS"
        state.step == AuthStep.SCOOTER_SELECT && state.isLoading -> "Finding your scooter"
        state.step == AuthStep.SCOOTER_SELECT && state.scooters.isEmpty() -> "Scooter unavailable"
        state.step == AuthStep.SCOOTER_SELECT -> "Choose your scooter"
        state.isLoading -> "Checking your session"
        else -> "Your session ended"
    }

    BackHandler(enabled = !state.isLoading && (blocked || state.step != AuthStep.PHONE)) {
        onBackToPhone()
    }
    LaunchedEffect(state.step, blocked) { scroll.scrollTo(0) }
    val showScooter = !keyboardOpen && (state.step == AuthStep.PHONE || blocked)
    Column(
        Modifier.fillMaxSize().glassBackdrop().imePadding().verticalScroll(scroll),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
            if (showScooter) ScooterStudio(
                Modifier.fillMaxWidth().heightIn(max = 410.dp).aspectRatio(1.24f),
                welcome = true
            )
            Row(Modifier.padding(start = 20.dp, top = 18.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Surface(shape = CircleShape, color = colors.primary) {
                    Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.Bolt, null, Modifier.size(27.dp), tint = colors.onPrimary)
                    }
                }
                Text(androidx.compose.ui.res.stringResource(io.ather.pro.R.string.app_name), style = MaterialTheme.typography.titleLarge, color = colors.onSurface)
            }
        }
        GlassCard(Modifier.widthIn(max = 488.dp).fillMaxWidth().padding(horizontal = 16.dp)
            .offset(y = if (showScooter) (-16).dp else 0.dp), shape = MaterialTheme.shapes.extraLarge) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) content@{
                if (state.step == AuthStep.PHONE && !blocked) {
                    BluetoothButton(onBluetooth, enabled = !state.isLoading)
                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = .6f))
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    val detail = when {
                        blocked -> problem?.description
                        state.step == AuthStep.PHONE -> "We’ll text a code to your registered number."
                        state.step == AuthStep.OTP -> "Enter the code sent to +${PhoneNumbers.country(state.countryCode).dialCode} ${state.phone}."
                        else -> null
                    }
                    if (detail != null) Text(
                        detail, style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                if (blocked) {
                    BluetoothButton(onBluetooth, enabled = !state.isLoading)
                    OutlinedButton(onClick = { openAtherApp(context) }, modifier = actionSize) {
                        Text("Open official Ather app")
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(18.dp))
                    }
                    TextButton(onClick = onBackToPhone, modifier = Modifier.fillMaxWidth()) {
                        Text("Back to sign-in")
                    }
                    return@content
                }

                val message = problem?.takeUnless { it == OtpError.NUMBER }?.description ?: state.errorMessage
                when {
                    message != null -> Notice(message, isError = true)
                    expiredSession != null && state.step == AuthStep.PHONE ->
                        Notice("Your session expired. Sign in again to reconnect.", isError = false)
                }
                when (state.step) {
                    AuthStep.PHONE -> PhoneStep(
                        phone = state.phone,
                        countryCode = state.countryCode,
                        numberError = problem == OtpError.NUMBER,
                        onCountryChanged = onCountryChanged,
                        isLoading = state.isLoading,
                        onPhoneChanged = onPhoneChanged,
                        onRequestOtp = onRequestOtp,
                        onSignInWithToken = onSignInWithToken
                    )
                    AuthStep.OTP -> OtpStep(state, onOtpChanged, onVerifyOtp, onRequestOtp, onBackToPhone)
                    AuthStep.SCOOTER_SELECT -> ScooterStep(
                        state.scooters, state.isLoading, onSelectScooter, onRetryScooters, onBackToPhone
                    )
                    // MainActivity also checks expiry. READY may become stale while the app is open.
                    AuthStep.READY -> if (state.isLoading) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else {
                        Button(onClick = onBackToPhone, modifier = actionSize) { Text("Sign in again") }
                    }
                }
            }
        }
        if (showScooter) Text(
            androidx.compose.ui.res.stringResource(io.ather.pro.R.string.independent_notice),
            modifier = Modifier.widthIn(max = 460.dp).padding(horizontal = 24.dp),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(Modifier.height(18.dp))
    }
}

private val actionSize = Modifier.fillMaxWidth().heightIn(min = 54.dp)

@Composable
private fun BluetoothButton(onClick: () -> Unit, enabled: Boolean) {
    Button(
        onClick = onClick, enabled = enabled, modifier = actionSize,
        shape = MaterialTheme.shapes.large,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Icon(Icons.Filled.Bluetooth, contentDescription = null, Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Connect via Bluetooth", style = MaterialTheme.typography.titleMedium)
            Text("No sign-in needed", style = MaterialTheme.typography.bodySmall)
        }
        Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(20.dp))
    }
}

@Composable
private fun Notice(message: String, isError: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        color = if (isError) colors.errorContainer else colors.secondaryContainer,
        shape = MaterialTheme.shapes.small
    ) {
        Text(message, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

private fun openAtherApp(context: Context) {
    val packageName = "com.athermobileapp"
    val launch = context.packageManager.getLaunchIntentForPackage(packageName)
        ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$packageName"))
    try {
        context.startActivity(launch)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "Search for Ather by Ather Energy in Google Play.", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun PhoneStep(
    phone: String,
    countryCode: String,
    numberError: Boolean,
    isLoading: Boolean,
    onCountryChanged: (String) -> Unit,
    onPhoneChanged: (String) -> Unit,
    onRequestOtp: () -> Unit,
    onSignInWithToken: (String) -> Unit
) {
    var showCountries by remember { mutableStateOf(false) }
    val country = PhoneNumbers.country(countryCode)
    val keyboard = LocalSoftwareKeyboardController.current
    val canSubmit = !isLoading && phone.isNotBlank()
    val submit = { if (canSubmit) { keyboard?.hide(); onRequestOtp() } }
    val largeText = LocalDensity.current.fontScale >= 1.4f
    val chooseCountry = @Composable { modifier: Modifier ->
        OutlinedButton(
            onClick = { showCountries = true },
            enabled = !isLoading,
            contentPadding = PaddingValues(horizontal = 12.dp),
            shape = MaterialTheme.shapes.medium,
            modifier = modifier.heightIn(min = 56.dp).semantics {
                contentDescription = "Change country, ${country.label}"
            }
        ) {
            Text(if (largeText) country.label else "+${country.dialCode}", style = MaterialTheme.typography.bodyLarge)
            Icon(Icons.Default.ArrowDropDown, null)
        }
    }
    if (largeText) chooseCountry(Modifier.fillMaxWidth())
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (!largeText) chooseCountry(Modifier)
        OutlinedTextField(
            value = phone,
            onValueChange = onPhoneChanged,
            enabled = !isLoading,
            modifier = Modifier.weight(1f),
            isError = numberError,
            label = { Text("Mobile number", maxLines = 1) },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            colors = authFieldColors()
        )
    }
    if (numberError) {
        Text(
            OtpError.NUMBER.description,
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error
        )
    }
    io.ather.pro.ui.motion.FilledActionButton(onClick = submit, enabled = canSubmit, modifier = actionSize) {
        Text(if (isLoading) "Sending…" else "Send SMS code")
    }

    var showAdvanced by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf("") }
    io.ather.pro.ui.motion.TextActionButton(onClick = { showAdvanced = !showAdvanced },
        enabled = !isLoading, modifier = Modifier.fillMaxWidth()) {
        Text(if (showAdvanced) "Hide advanced options" else "Advanced options",
            style = MaterialTheme.typography.bodyMedium)
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = showAdvanced,
        enter = androidx.compose.animation.fadeIn(io.ather.pro.ui.motion.Motion.standard()) +
            androidx.compose.animation.expandVertically(animationSpec = io.ather.pro.ui.motion.Motion.standard()),
        exit = androidx.compose.animation.fadeOut(io.ather.pro.ui.motion.Motion.standard()) +
            androidx.compose.animation.shrinkVertically(animationSpec = io.ather.pro.ui.motion.Motion.standard())
    ) {
        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            Text(
                "Session credentials give access to your account. Never share them or use credentials from someone else.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it.trim() },
                enabled = !isLoading,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Session JWT or refresh token") },
                placeholder = { Text("eyJhbGciOi… or refresh token", maxLines = 1) },
                textStyle = MaterialTheme.typography.bodySmall,
                singleLine = false,
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                colors = authFieldColors()
            )
            io.ather.pro.ui.motion.FilledActionButton(
                onClick = { keyboard?.hide(); onSignInWithToken(token) },
                enabled = !isLoading && token.length > 20,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) {
                Text("Sign in with token")
            }
        }
    }
    if (showCountries) CountryPicker(countryCode, onDismiss = { showCountries = false }) {
        onCountryChanged(it)
        showCountries = false
    }
}

@Composable
private fun CountryPicker(selected: String, onDismiss: () -> Unit, onSelected: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(query) {
        PhoneNumbers.countries.filter {
            it.name.contains(query.trim(), ignoreCase = true) ||
                it.region.contains(query.trim(), ignoreCase = true) ||
                ("+${it.dialCode}").contains(query.trim())
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Choose your country") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(query, { query = it }, label = { Text("Country or calling code") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(filtered, key = { it.region }) { country ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onSelected(country.region) }
                                .heightIn(min = 48.dp).padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(country.label, Modifier.weight(1f))
                            if (country.region == selected) Icon(Icons.Default.Check, "Selected")
                        }
                    }
                    if (filtered.isEmpty()) item { Text("No countries found") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun OtpStep(
    state: AuthUiState,
    onOtpChanged: (String) -> Unit,
    onVerifyOtp: () -> Unit,
    onResend: () -> Unit,
    onBack: () -> Unit
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val canSubmit = !state.isLoading && state.otp.length in 4..8
    val submit = { if (canSubmit) { keyboard?.hide(); onVerifyOtp() } }
    val deadline = state.resendAvailableAtMillis
    fun remaining() = ((deadline - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)
    val secondsLeft by produceState(remaining(), deadline) {
        value = remaining()
        while (value > 0) {
            delay(1000)
            value = remaining()
        }
    }
    OutlinedTextField(
        value = state.otp,
        onValueChange = onOtpChanged,
        enabled = !state.isLoading,
        modifier = Modifier.fillMaxWidth(),
        label = { Text("SMS code") },
        textStyle = MaterialTheme.typography.headlineSmall.copy(letterSpacing = 5.sp),
        isError = state.otpError == OtpError.VERIFY,
        singleLine = true,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        colors = authFieldColors()
    )
    io.ather.pro.ui.motion.FilledActionButton(onClick = submit, enabled = canSubmit, modifier = actionSize) {
        Text(if (state.isLoading && !state.resending) "Verifying…" else "Verify code")
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        TextButton(
            onClick = { keyboard?.hide(); onResend() },
            enabled = !state.isLoading && secondsLeft == 0L
        ) {
            Text(when {
                state.resending -> "Sending…"
                secondsLeft > 0 -> "Resend code in ${secondsLeft}s"
                else -> "Resend code"
            })
        }
        TextButton(onClick = onBack, enabled = !state.isLoading) { Text("Change mobile number") }
    }
}

@Composable
private fun ScooterStep(
    scooters: List<DiscoveredScooter>,
    isLoading: Boolean,
    onSelectScooter: (DiscoveredScooter) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    if (isLoading) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    scooters.forEach { scooter ->
        Card(onClick = { onSelectScooter(scooter) }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(scooter.displayName, style = MaterialTheme.typography.titleMedium)
                listOfNotNull(scooter.modelType, scooter.registration, scooter.colour).forEach {
                    Text(it, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    Button(onClick = onRetry, modifier = actionSize) {
        Text(if (scooters.isEmpty()) "Try again" else "Refresh list")
    }
    TextButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Start over") }
}

@Composable
private fun authFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    cursorColor = MaterialTheme.colorScheme.primary
)
