package com.example.supervisor_client.auth

import com.example.supervisor_client.BuildConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

class SupervisorEnrollmentClient(
    private val apiBaseUrl: String = BuildConfig.API_BASE_URL,
    private val supabaseUrl: String = BuildConfig.SUPABASE_URL,
    private val publishableKey: String = BuildConfig.SUPABASE_PUBLISHABLE_KEY,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    fun exchangeOAuthCode(authCode: String, verifier: String): String {
        requireConfigured(supabaseUrl, "Supabase URL")
        requireConfigured(publishableKey, "Supabase publishable key")
        val response = request(
            url = "${supabaseUrl.trimEnd('/')}/auth/v1/token?grant_type=pkce",
            method = "POST",
            headers = mapOf("apikey" to publishableKey),
            body = json.encodeToString(
                OAuthCodeExchange(
                    authCode = authCode,
                    codeVerifier = verifier
                )
            )
        )
        return json.decodeFromString<OAuthTokenResponse>(response).accessToken
    }

    fun enroll(
        accessToken: String,
        deviceId: String,
        displayName: String
    ): EnrollmentResult {
        requireConfigured(apiBaseUrl, "API base URL")
        val response = request(
            url = "${apiBaseUrl.trimEnd('/')}/api/v1/devices/enroll",
            method = "POST",
            headers = mapOf("Authorization" to "Bearer $accessToken"),
            body = json.encodeToString(
                DeviceEnrollmentRequest(
                    deviceId = deviceId,
                    displayName = displayName
                )
            )
        )
        return json.decodeFromString(response)
    }

    private fun request(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String
    ): String {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json")
        headers.forEach(connection::setRequestProperty)

        try {
            connection.outputStream.bufferedWriter().use { writer ->
                writer.write(body)
                writer.flush()
            }
            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val response = stream?.bufferedReader()?.use(BufferedReader::readText)
                ?: ""
            if (responseCode !in 200..299) {
                throw SupervisorApiException(responseCode)
            }
            return response
        } catch (error: IOException) {
            if (error is SupervisorApiException) {
                throw error
            }
            throw IOException("Supervisor API request failed", error)
        } finally {
            connection.disconnect()
        }
    }

    private fun requireConfigured(value: String, label: String) {
        require(value.isNotBlank()) { "$label is not configured" }
    }
}

class SupervisorApiException(val statusCode: Int) :
    IOException("Supervisor API request failed with HTTP $statusCode")

@Serializable
private data class OAuthCodeExchange(
    @SerialName("auth_code") val authCode: String,
    @SerialName("code_verifier") val codeVerifier: String
)

@Serializable
private data class OAuthTokenResponse(
    @SerialName("access_token") val accessToken: String
)

@Serializable
private data class DeviceEnrollmentRequest(
    val deviceId: String,
    val displayName: String
)

@Serializable
data class EnrollmentResult(
    val enrollment: EnrollmentRecord,
    val credential: String
)

@Serializable
data class EnrollmentRecord(
    val enrollmentId: String,
    val userId: String,
    val deviceId: String,
    val displayName: String?,
    val status: String
)
