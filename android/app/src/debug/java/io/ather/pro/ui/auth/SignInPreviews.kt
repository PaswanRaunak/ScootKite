package io.ather.pro.ui.auth

import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import io.ather.pro.data.auth.AuthStep
import io.ather.pro.data.auth.AuthUiState
import io.ather.pro.data.auth.OtpError
import io.ather.pro.ui.theme.AtherProTheme

@Preview
@Composable
fun VerificationRequiredPreview() {
    SignInPreview(AuthUiState(otpError = OtpError.APP_VERIFICATION))
}

@Preview
@Composable
fun CodeEntryPreview() {
    SignInPreview(AuthUiState(step = AuthStep.OTP, countryCode = "US", phone = "2025550144",
        resendAvailableAtMillis = System.currentTimeMillis() + 30_000L))
}

@Composable
private fun SignInPreview(state: AuthUiState) {
    AtherProTheme {
        Surface(Modifier.systemBarsPadding()) {
            AuthScreen(
                state = state, onPhoneChanged = {}, onCountryChanged = {}, onOtpChanged = {},
                onRequestOtp = {}, onSignInWithToken = {}, onVerifyOtp = {}, onSelectScooter = {},
                onRetryScooters = {}, onBluetooth = {}, onBackToPhone = {}
            )
        }
    }
}
