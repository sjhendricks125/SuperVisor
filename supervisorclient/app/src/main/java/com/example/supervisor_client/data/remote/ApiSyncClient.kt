package com.example.supervisor_client.data.remote

import com.example.supervisor_client.BuildConfig
import com.example.supervisor_client.auth.DeviceEnrollment
import com.example.supervisor_client.data.local.AppChangeEventEntity
import com.example.supervisor_client.data.local.BatteryPingEntity
import com.example.supervisor_client.data.local.ContactEntity
import com.example.supervisor_client.data.local.InstalledAppEntity
import com.example.supervisor_client.data.local.LocationPingEntity
import com.example.supervisor_client.data.local.MessageNotificationLogEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

sealed interface SyncResult {
    data class Success(val accepted: SyncSummary) : SyncResult
    data object Unauthorized : SyncResult
    data object EnrollmentPending : SyncResult
    data object EnrollmentRevoked : SyncResult
    data class Rejected(val statusCode: Int) : SyncResult
    data class Retryable(val cause: IOException) : SyncResult
}

class ApiSyncClient(
    private val baseUrl: String = BuildConfig.API_BASE_URL,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = true
    }
) {
    fun sync(
        enrollment: DeviceEnrollment,
        request: SyncRequest
    ): SyncResult {
        if (baseUrl.isBlank()) {
            return SyncResult.Retryable(IOException("API base URL is not configured"))
        }

        val connection = try {
            URI("${baseUrl.trimEnd('/')}/api/v1/sync")
                .toURL()
                .openConnection() as HttpURLConnection
        } catch (error: IOException) {
            return SyncResult.Retryable(error)
        }
        connection.requestMethod = "POST"
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json")
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty(
            "Authorization",
            "Device ${enrollment.credential}"
        )

        return try {
            connection.outputStream.bufferedWriter().use {
                it.write(json.encodeToString(request))
            }
            val statusCode = connection.responseCode
            val stream = if (statusCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }
            val body = stream?.bufferedReader()?.use(BufferedReader::readText).orEmpty()
            when {
                statusCode in 200..299 ->
                    SyncResult.Success(
                        json.decodeFromString<SyncResponse>(body).accepted
                    )
                statusCode == 401 -> SyncResult.Unauthorized
                statusCode == 403 -> errorResult(body)
                statusCode == 408 || statusCode == 429 || statusCode >= 500 ->
                    SyncResult.Retryable(
                        IOException("Sync request failed with HTTP $statusCode")
                    )
                else -> SyncResult.Rejected(statusCode)
            }
        } catch (error: IOException) {
            SyncResult.Retryable(error)
        } catch (error: SerializationException) {
            SyncResult.Retryable(
                IOException("Supervisor API returned an invalid response", error)
            )
        } finally {
            connection.disconnect()
        }
    }

    private fun errorResult(body: String): SyncResult {
        val error = try {
            json.decodeFromString<ApiError>(body).error
        } catch (_: SerializationException) {
            return SyncResult.Rejected(403)
        }
        return when (error) {
            "enrollment_pending" -> SyncResult.EnrollmentPending
            "enrollment_revoked" -> SyncResult.EnrollmentRevoked
            else -> SyncResult.Rejected(403)
        }
    }
}

@Serializable
data class SyncRequest(
    val deviceId: String,
    val locationPings: List<LocationPing>,
    val batteryPings: List<BatteryPing>,
    val installedApps: List<InstalledApp>,
    val appChangeEvents: List<AppChangeEvent>,
    val messageNotificationLogs: List<MessageNotificationLog>,
    val contacts: List<Contact>? = null
)

@Serializable
data class LocationPing(
    val id: Long,
    val timestamp: Long,
    val latitude: Double?,
    val longitude: Double?,
    val altitude: Double?,
    val accuracyRadius: Double?,
    val signalQuality: String,
    val status: String,
    val isSynced: Boolean
)

@Serializable
data class BatteryPing(
    val id: Long,
    val timestamp: Long,
    val levelPercent: Int?,
    val isCharging: Boolean?,
    val plugType: String?,
    val health: String?,
    val temperatureCelsius: Double?,
    val voltageMillivolts: Int?,
    val isPowerSaveMode: Boolean?,
    val levelCategory: String,
    val status: String,
    val isSynced: Boolean
)

@Serializable
data class InstalledApp(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val isSystemApp: Boolean,
    val firstSeen: Long,
    val lastSeen: Long
)

@Serializable
data class AppChangeEvent(
    val id: Long,
    val timestamp: Long,
    val packageName: String,
    val appName: String?,
    val versionName: String?,
    val isSystemApp: Boolean?,
    val eventType: String
)

@Serializable
data class MessageNotificationLog(
    val id: Long,
    val timestamp: Long,
    val sender: String
)

@Serializable
data class Contact(
    val id: Long,
    val name: String?,
    val phoneNumber: String?
)

@Serializable
private data class SyncResponse(
    val accepted: SyncSummary
)

@Serializable
data class SyncSummary(
    val locationPings: Int,
    val batteryPings: Int,
    val installedApps: Int,
    val appChangeEvents: Int,
    val messageNotificationLogs: Int,
    val contacts: Int
)

@Serializable
private data class ApiError(val error: String)

internal fun LocationPingEntity.toRemote() = LocationPing(
    id = id,
    timestamp = timestamp,
    latitude = latitude,
    longitude = longitude,
    altitude = altitude,
    accuracyRadius = accuracyRadius?.toDouble(),
    signalQuality = signalQuality,
    status = status,
    isSynced = isSynced
)

internal fun BatteryPingEntity.toRemote() = BatteryPing(
    id = id,
    timestamp = timestamp,
    levelPercent = levelPercent,
    isCharging = isCharging,
    plugType = plugType,
    health = health,
    temperatureCelsius = temperatureCelsius?.toDouble(),
    voltageMillivolts = voltageMillivolts,
    isPowerSaveMode = isPowerSaveMode,
    levelCategory = levelCategory,
    status = status,
    isSynced = isSynced
)

internal fun InstalledAppEntity.toRemote() = InstalledApp(
    packageName = packageName,
    appName = appName,
    versionName = versionName,
    isSystemApp = isSystemApp,
    firstSeen = firstSeen,
    lastSeen = lastSeen
)

internal fun AppChangeEventEntity.toRemote() = AppChangeEvent(
    id = id,
    timestamp = timestamp,
    packageName = packageName,
    appName = appName,
    versionName = versionName,
    isSystemApp = isSystemApp,
    eventType = eventType
)

internal fun MessageNotificationLogEntity.toRemote() = MessageNotificationLog(
    id = id,
    timestamp = timestamp,
    sender = sender
)

internal fun ContactEntity.toRemote() = Contact(
    id = id,
    name = name,
    phoneNumber = phoneNumber
)
