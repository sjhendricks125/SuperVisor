package com.example.supervisor_client

import android.app.Application
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.supervisor_client.auth.DeviceEnrollmentStore
import com.example.supervisor_client.data.local.AppDatabase
import com.example.supervisor_client.data.local.MessageLogDatabase
import com.example.supervisor_client.workers.SyncWorker
import java.util.concurrent.TimeUnit

class SuperVisorApp : Application() {

    val database: AppDatabase by lazy {
        AppDatabase.getInstance(this)
    }

    val messageLogDatabase: MessageLogDatabase by lazy {
        MessageLogDatabase.getInstance(this)
    }

    val enrollmentStore: DeviceEnrollmentStore by lazy {
        DeviceEnrollmentStore.create(this)
    }

    override fun onCreate() {
        super.onCreate()

        val syncWork = PeriodicWorkRequestBuilder<SyncWorker>(
            15,
            TimeUnit.MINUTES
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        val workManager = WorkManager.getInstance(this)
        workManager.cancelUniqueWork(LEGACY_SYNC_WORK_NAME)
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_SYNC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            syncWork
        )
    }

    private companion object {
        const val PERIODIC_SYNC_WORK_NAME = "api_sync_v2"
        const val LEGACY_SYNC_WORK_NAME = "location_ping_maintenance"
    }
}