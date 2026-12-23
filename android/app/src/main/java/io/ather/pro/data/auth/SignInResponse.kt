package io.ather.pro.data.auth

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import okhttp3.Response
import java.io.IOException

enum class OtpError(val description: String) {
    NUMBER("Check the number and country code."),
    APP_VERIFICATION("Ather couldn’t verify ScootKite. You can access your account in the official Ather app. Signing in there won’t connect ScootKite."),
    VERSION("Ather no longer accepts this app version. Check for an update or use the official Ather app."),
    RATE_LIMIT("Too many attempts. Wait a few minutes before trying again."),
    CONNECTION("Couldn’t reach Ather. Check your connection and try again."),
    RESPONSE("Ather returned an unexpected response. Try again later."),
    SEND("Couldn’t send a code. Check the mobile number and try again."),
    VERIFY("Couldn’t verify the code. Check the latest SMS or request a new code.")
}

internal class SignInException(val problem: OtpError) : IOException(problem.description)

/** Keep server text out of the UI. Some responses report a failure inside HTTP 200. */
internal fun Response.readSignInResult(): Result<JsonObject> = runCatching {
    use { response ->
        if (response.code == 429) throw SignInException(OtpError.RATE_LIMIT)
        if (response.code >= 500) throw SignInException(OtpError.CONNECTION)
        val raw = response.body?.string().orEmpty()
        val root = try {
            JsonParser.parseString(raw).takeIf { it.isJsonObject }?.asJsonObject
        } catch (_: JsonParseException) {
            null
        } ?: throw SignInException(OtpError.RESPONSE)
        fun field(key: String) = root[key]?.takeIf { it.isJsonPrimitive }?.asString
        val code = field("errorCode")?.toIntOrNull()
        val hasError = when (val error = root["error"]) {
            null -> false
            else -> !error.isJsonNull && (!error.isJsonPrimitive || error.asString !in listOf("", "false", "0"))
        }
        when {
            code == 1013 || code == 1014 -> throw SignInException(OtpError.APP_VERIFICATION)
            listOf("message", "error", "msg").any {
                field(it)?.contains("Outdated App version", ignoreCase = true) == true
            } -> throw SignInException(OtpError.VERSION)
            !response.isSuccessful || hasError || field("success") == "false" ||
                (code != null && code != 0 && code != 200) -> error("Sign-in request rejected")
        }
        root
    }
}
