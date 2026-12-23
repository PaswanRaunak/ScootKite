package io.ather.pro.data.auth

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SignInTest {
    private val first = LoginPkce.Pair("first", "challenge-one")
    private val replacement = LoginPkce.Pair("second", "challenge-two")
    private val entered = AuthUiState(phone = "123", countryCode = "GB")
        .codeSent(first, 1_000L).copy(otp = "1234")

    private fun reply(status: Int, body: String) = Response.Builder()
        .request(Request.Builder().url("https://example.invalid/").build())
        .protocol(Protocol.HTTP_1_1)
        .code(status)
        .message("test")
        .body(body.toResponseBody())
        .build().readSignInResult()

    private fun problem(status: Int, body: String): OtpError? =
        AuthUiState().codeFailed(reply(status, body).exceptionOrNull()!!).otpError

    @Test fun appVerificationFailureNeverAdvancesToSms() {
        for (status in listOf(200, 403)) {
            for (code in listOf(1013, 1014)) {
                assertEquals(OtpError.APP_VERIFICATION, problem(status, """{"errorCode":"$code"}"""))
            }
        }
        assertEquals(OtpError.VERSION, problem(400, """{"message":"Outdated App version"}"""))
    }

    @Test fun reportsNetworkAndServerErrorsWithoutEchoingTheBody() {
        assertEquals(OtpError.RATE_LIMIT, problem(429, ""))
        assertEquals(OtpError.CONNECTION, problem(503, "<html>unavailable</html>"))
        assertEquals(OtpError.SEND, problem(400, """{"message":"untrusted server message"}"""))
        assertEquals(OtpError.SEND, problem(200, """{"success":false}"""))
        assertEquals(OtpError.SEND, problem(200, """{"error":"rejected"}"""))
        assertEquals(OtpError.SEND, problem(200, """{"error":{"message":"rejected"}}"""))
        assertEquals(OtpError.SEND, problem(200, """{"errorCode":1234}"""))
        assertEquals(OtpError.VERIFY, entered.codeFailed(
            reply(400, """{"message":"incorrect code"}""").exceptionOrNull()!!, verifying = true
        ).otpError)
    }

    @Test fun malformedSuccessIsNotASentCode() {
        for (body in listOf("", "null", "[]", "{", "not json")) {
            assertEquals(OtpError.RESPONSE, problem(200, body))
        }
        assertTrue(reply(200, """{"success":true}""").isSuccess)
        assertTrue(reply(200, """{"success":true,"error":null,"errorCode":0}""").isSuccess)
    }

    @Test fun unsuccessfulResendKeepsFirstCodeAndChallenge() {
        val failed = entered.copy(isLoading = true, resending = true).codeFailed(IOException())
        assertEquals(entered.copy(otpError = OtpError.CONNECTION), failed)
    }

    @Test fun acceptedResendReplacesChallengeClearsInputAndRestartsCountdown() {
        val next = entered.copy(isLoading = true, resending = true, otpError = OtpError.SEND)
            .codeSent(replacement, 31_000L)
        assertEquals(AuthStep.OTP, next.step)
        assertEquals(replacement, next.pkce)
        assertEquals("", next.otp)
        assertEquals(61_000L, next.resendAvailableAtMillis)
        assertFalse(next.isLoading)
        assertFalse(next.resending)
        assertNull(next.otpError)
    }

    @Test fun startOverKeepsOnlyThePhoneNumberAndCountry() {
        val pending = entered.copy(
            step = AuthStep.SCOOTER_SELECT, pendingToken = "test", pendingRefreshToken = "test",
            errorMessage = "test", scooters = listOf(DiscoveredScooter("test", "test"))
        )
        assertEquals(AuthUiState(phone = "123", countryCode = "GB"), pending.startOver())
    }
}
