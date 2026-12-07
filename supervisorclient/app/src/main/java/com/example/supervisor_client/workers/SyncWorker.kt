package com.example.supervisor_client.workers

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.supervisor_client.SuperVisorApp
import com.example.supervisor_client.auth.DeviceEnrollmentStatus
import com.example.supervisor_client.auth.owns
import com.example.supervisor_client.collectors.apps.AppInstallCollectorStub
import com.example.supervisor_client.data.local.AppDatabase
import com.example.supervisor_client.data.local.MonitoringConfigStore
import com.example.supervisor_client.data.remote.ApiSyncClient
import com.example.supervisor_client.data.remote.SyncRequest
import com.example.supervisor_client.data.remote.SyncResult
import com.example.supervisor_client.data.remote.toRemote

class SyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as SuperVisorApp
        val enrollment = app.enrollmentStore.get()
            ?: return Result.success()
        if (enrollment.status == DeviceEnrollmentStatus.REVOKED) {
            return Result.failure()
        }

        val cutoff = AppDatabase.thirtyDayCutoffMillis()
        val locationDao = app.database.locationPingDao()
        val batteryDao = app.database.batteryPingDao()
        val appEventDao = app.database.appChangeEventDao()
        val messageDao = app.messageLogDatabase.messageNotificationLogDao()

        locationDao.purgePingsOlderThan(cutoff)
        batteryDao.purgePingsOlderThan(cutoff)
        appEventDao.purgeEventsOlderThan(cutoff)
        messageDao.purgeLogsOlderThan(cutoff)

        val installedApps = app.database.installedAppDao()
            .getAllApps()
            .filter { enrollment.owns(it.enrollmentId) }
        val contactsAllowed =
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.READ_CONTACTS
            ) == PackageManager.PERMISSION_GRANTED
        val contacts = if (contactsAllowed) {
            app.database.contactDao().getAllContacts()
                .filter { enrollment.owns(it.enrollmentId) }
        } else {
            emptyList()
        }

        var remaining = MAX_SYNC_ROWS - installedApps.size - contacts.size
        if (remaining < 0) {
            Log.e(TAG, "Static sync snapshots exceed API row limit")
            return Result.failure()
        }

        val locationPings = locationDao.getUnsyncedPings()
            .filter { enrollment.owns(it.enrollmentId) }
            .take(remaining)
        remaining -= locationPings.size
        val batteryPings = batteryDao.getUnsyncedPings()
            .filter { enrollment.owns(it.enrollmentId) }
            .take(remaining)
        remaining -= batteryPings.size
        val appChangeEvents = appEventDao.getUnsyncedEvents(enrollment.enrollmentId)
            .take(remaining)
        remaining -= appChangeEvents.size
        val messages = if (
            MonitoringConfigStore.isMessageNotificationLoggingEnabled(
                applicationContext
            )
        ) {
            messageDao.getUnsyncedLogs(enrollment.enrollmentId).take(remaining)
        } else {
            emptyList()
        }

        val request = SyncRequest(
            deviceId = enrollment.deviceId,
            locationPings = locationPings.map { it.toRemote() },
            batteryPings = batteryPings.map { it.toRemote() },
            installedApps = installedApps.map { it.toRemote() },
            appChangeEvents = appChangeEvents.map { it.toRemote() },
            messageNotificationLogs = messages.map { it.toRemote() },
            contacts = if (contactsAllowed) contacts.map { it.toRemote() } else null
        )

        return when (ApiSyncClient().sync(enrollment, request)) {
            is SyncResult.Success -> {
                if (enrollment.status == DeviceEnrollmentStatus.PENDING) {
                    AppInstallCollectorStub(applicationContext)
                        .logAllInstalledApps()
                }
                app.enrollmentStore.markActive()
                if (locationPings.isNotEmpty()) {
                    locationDao.markPingsAsSynced(locationPings.map { it.id })
                }
                if (batteryPings.isNotEmpty()) {
                    batteryDao.markPingsAsSynced(batteryPings.map { it.id })
                }
                if (appChangeEvents.isNotEmpty()) {
                    appEventDao.markEventsAsSynced(appChangeEvents.map { it.id })
                }
                if (messages.isNotEmpty()) {
                    messageDao.markLogsAsSynced(messages.map { it.id })
                }
                Result.success()
            }
            SyncResult.EnrollmentPending -> {
                app.enrollmentStore.markPending()
                Result.retry()
            }
            SyncResult.EnrollmentRevoked,
            SyncResult.Unauthorized -> {
                app.enrollmentStore.markRevoked()
                Result.failure()
            }
            is SyncResult.Retryable -> Result.retry()
            is SyncResult.Rejected -> Result.failure()
        }
    }

    private companion object {
        const val MAX_SYNC_ROWS = 1_000
        const val TAG = "SupervisorSync"
    }
}
