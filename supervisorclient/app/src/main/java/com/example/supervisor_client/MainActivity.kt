package com.example.supervisor_client

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.supervisor_client.auth.DeviceEnrollmentStatus
import com.example.supervisor_client.auth.Pkce
import com.example.supervisor_client.auth.SupervisorEnrollmentClient
import com.example.supervisor_client.collectors.apps.AppInstallCollectorStub
import com.example.supervisor_client.collectors.battery.BatteryCollector
import com.example.supervisor_client.collectors.contacts.ContactsCollector
import com.example.supervisor_client.collectors.contacts.ContactsParser
import com.example.supervisor_client.collectors.location.LocationCollectorStub
import com.example.supervisor_client.collectors.messages.MessageLogCollector
import com.example.supervisor_client.data.local.BatteryConfigStore
import com.example.supervisor_client.data.local.BatteryPingEntity
import com.example.supervisor_client.data.local.LocationPingEntity
import com.example.supervisor_client.data.local.MessageNotificationLogEntity
import com.example.supervisor_client.data.local.MonitoringConfigStore
import com.example.supervisor_client.databinding.ActivityMainBinding
import com.example.supervisor_client.services.BatteryMonitoringService
import com.example.supervisor_client.services.MonitoringApplicationInstallsService
import com.example.supervisor_client.services.MonitoringForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter


class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private var monitoringEnabled = false
    private var batteryMonitoringEnabled = false
    private var updatingMessageLoggingSwitch = false

    private val locationDao by lazy {
        (application as SuperVisorApp).database.locationPingDao()
    }

    private val messageNotificationLogDao by lazy {
        (application as SuperVisorApp)
            .messageLogDatabase
            .messageNotificationLogDao()
    }

    private val locationCollector by lazy {
        LocationCollectorStub(this, locationDao)
    }

    private val batteryDao by lazy {
        (application as SuperVisorApp).database.batteryPingDao()
    }

    private val batteryCollector by lazy {
        BatteryCollector(this, batteryDao)
    }

    private val permissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissionStatus()
    }

    private val contactsPermissionRequest =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->

            if (granted) {
                saveContactsSnapshot()
            } else {
                Toast.makeText(
                    this,
                    "Contacts permission denied",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnTestContacts.setOnClickListener {

            val hasPermission =
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_CONTACTS
                ) == PackageManager.PERMISSION_GRANTED

            if (hasPermission) {
                saveContactsSnapshot()
            } else {
                contactsPermissionRequest.launch(
                    Manifest.permission.READ_CONTACTS
                )
            }
        }

        binding.btnEnrollDevice.setOnClickListener {
            startSupervisorEnrollment()
        }

        binding.btnClearEnrollment.setOnClickListener {
            (application as SuperVisorApp).enrollmentStore.clear()
            refreshEnrollmentStatus()
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.main) { v, insets ->
            val systemBars =
                insets.getInsets(WindowInsetsCompat.Type.systemBars())

            v.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                systemBars.bottom
            )

            insets
        }

        binding.etIntervalMinutes.setText(
            MonitoringConfigStore
                .getPingIntervalMinutes(this)
                .toString()
        )

        binding.etBatteryIntervalMinutes.setText(
            BatteryConfigStore
                .getPingIntervalMinutes(this)
                .toString()
        )

        binding.btnGrantPermissions.setOnClickListener {
            permissionRequest.launch(requiredPermissions())
        }

        binding.btnTestPing.setOnClickListener {
            lifecycleScope.launch {
                binding.btnTestPing.isEnabled = false

                try {
                    val ping =
                        locationCollector.collectAndStorePing()

                    refreshPermissionStatus(
                        "Last ping: ${ping.status}"
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    refreshPermissionStatus(
                        "Ping failed: ${
                            exception.message ?: "unknown error"
                        }"
                    )
                } finally {
                    if (!isDestroyed) {
                        binding.btnTestPing.isEnabled = true
                    }
                }
            }
        }

        binding.btnToggleService.setOnClickListener {
            toggleMonitoringService()
        }

        binding.switchMessageLogging.setOnCheckedChangeListener {
                _,
                enabled ->

            if (updatingMessageLoggingSwitch) {
                return@setOnCheckedChangeListener
            }

            MonitoringConfigStore
                .setMessageNotificationLoggingEnabled(
                    this,
                    enabled
                )

            if (enabled && !hasNotificationListenerAccess()) {
                binding.tvMessageLoggingStatus.setText(
                    R.string.notification_access_required
                )

                openNotificationAccessSettings()
            } else {
                refreshMessageLoggingStatus()
            }
        }

        binding.btnManageNotificationAccess.setOnClickListener {
            openNotificationAccessSettings()
        }

        binding.btnBatteryTestPing.setOnClickListener {
            lifecycleScope.launch {
                binding.btnBatteryTestPing.isEnabled = false

                try {
                    val ping =
                        batteryCollector.collectAndStorePing()

                    refreshBatteryStatus(
                        "Last ping: ${ping.status} | " +
                                "Battery: ${
                                    ping.levelPercent ?: "N/A"
                                }%"
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (exception: Exception) {
                    refreshBatteryStatus(
                        "Ping failed: ${
                            exception.message ?: "unknown error"
                        }"
                    )
                } finally {
                    if (!isDestroyed) {
                        binding.btnBatteryTestPing.isEnabled = true
                    }
                }
            }
        }

        binding.btnBatteryToggleService.setOnClickListener {
            toggleBatteryMonitoringService()
        }

        // ---------------------------------------------------------
        // Application installation monitoring
        // ---------------------------------------------------------

        // Perform the initial scan of currently installed apps.
        AppInstallCollectorStub(this).logAllInstalledApps()

        // Start the background service that watches for installs
        // and uninstalls.
        val appInstallServiceIntent = Intent(
            this,
            MonitoringApplicationInstallsService::class.java
        )

        ContextCompat.startForegroundService(
            this,
            appInstallServiceIntent
        )

        // ---------------------------------------------------------
        // Application monitoring screen navigation
        // ---------------------------------------------------------

        binding.viewInstalledAppsButton.setOnClickListener {
            val intent = Intent(
                this,
                InstalledAppsActivity::class.java
            )

            startActivity(intent)
        }

        binding.viewAppChangesButton.setOnClickListener {
            val intent = Intent(
                this,
                AppChangesActivity::class.java
            )

            startActivity(intent)
        }

        // ---------------------------------------------------------
        // Location logs
        // ---------------------------------------------------------

        lifecycleScope.launch {
            locationDao.getAllPingsFlow().collect { pings ->
                binding.tvPingLogs.text =
                    pings.joinToString(separator = "\n\n") {
                        formatPing(it)
                    }.ifEmpty {
                        "No location pings yet."
                    }
            }
        }

        // ---------------------------------------------------------
        // Battery logs
        // ---------------------------------------------------------

        lifecycleScope.launch {
            batteryDao.getAllPingsFlow().collect { pings ->
                binding.tvBatteryLogs.text =
                    pings.joinToString(separator = "\n\n") {
                        formatBatteryPing(it)
                    }.ifEmpty {
                        "No battery pings yet."
                    }
            }
        }

        // ---------------------------------------------------------
        // Message notification logs
        // ---------------------------------------------------------

        lifecycleScope.launch {
            messageNotificationLogDao
                .getRecentLogsFlow()
                .collect { logs ->

                    binding.tvMessageLogs.text =
                        logs.joinToString(separator = "\n") {
                            formatMessageNotificationLog(it)
                        }.ifEmpty {
                            getString(
                                R.string.no_message_notification_logs
                            )
                        }
                }
        }

        refreshPermissionStatus()
        refreshMessageLoggingStatus()
        updateMonitoringButton()
        updateBatteryMonitoringButton()
        refreshBatteryStatus()
        refreshEnrollmentStatus()
        handleEnrollmentCallback(intent)
    }

    override fun onResume() {
        super.onResume()

        if (::binding.isInitialized) {

            monitoringEnabled =
                MonitoringForegroundService.isMonitoring

            batteryMonitoringEnabled =
                BatteryMonitoringService.isMonitoring

            updateMonitoringButton()
            updateBatteryMonitoringButton()

            if (!binding.etIntervalMinutes.hasFocus()) {
                binding.etIntervalMinutes.setText(
                    MonitoringConfigStore
                        .getPingIntervalMinutes(this)
                        .toString()
                )
            }

            if (!binding.etBatteryIntervalMinutes.hasFocus()) {
                binding.etBatteryIntervalMinutes.setText(
                    BatteryConfigStore
                        .getPingIntervalMinutes(this)
                        .toString()
                )
            }

            refreshPermissionStatus()
            refreshBatteryStatus()
            refreshMessageLoggingStatus()
            refreshEnrollmentStatus()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleEnrollmentCallback(intent)
    }

    private fun requiredPermissions(): Array<String> =
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

    private fun toggleMonitoringService() {

        if (monitoringEnabled) {

            startService(
                Intent(
                    this,
                    MonitoringForegroundService::class.java
                ).setAction(
                    MonitoringForegroundService
                        .ACTION_STOP_MONITORING
                )
            )

            monitoringEnabled = false
            updateMonitoringButton()

            refreshPermissionStatus(
                "Scheduled monitoring stopped."
            )

            return
        }

        val intervalMinutes =
            binding.etIntervalMinutes.text
                .toString()
                .trim()
                .toLongOrNull()

        if (
            intervalMinutes == null ||
            intervalMinutes !in 1L..10_080L
        ) {
            binding.etIntervalMinutes.error =
                "Enter an interval from 1 to 10080 minutes."

            return
        }

        binding.etIntervalMinutes.error = null

        if (!hasLocationPermission()) {

            refreshPermissionStatus(
                "Grant location permissions before starting monitoring."
            )

            permissionRequest.launch(
                requiredPermissions()
            )

            return
        }

        try {

            MonitoringForegroundService
                .startOrUpdateSchedule(
                    this,
                    intervalMinutes
                )

            monitoringEnabled = true
            updateMonitoringButton()

            refreshPermissionStatus(
                "Scheduled monitoring started."
            )

        } catch (exception: Exception) {

            monitoringEnabled = false
            updateMonitoringButton()

            refreshPermissionStatus(
                "Unable to start monitoring: ${
                    exception.message ?: "unknown error"
                }"
            )
        }
    }

    private fun updateMonitoringButton() {
        binding.btnToggleService.text =
            if (monitoringEnabled) {
                "Stop Scheduled Monitoring"
            } else {
                "Start Scheduled Monitoring"
            }
    }

    private fun hasLocationPermission(): Boolean {

        val hasFinePermission =
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        val hasCoarsePermission =
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        return hasFinePermission || hasCoarsePermission
    }

    private fun refreshPermissionStatus(
        message: String? = null
    ) {

        val hasFinePermission =
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        val hasCoarsePermission =
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED

        val permissionStatus = when {
            hasFinePermission ->
                "Fine location granted"

            hasCoarsePermission ->
                "Approximate location granted"

            else ->
                "Not granted"
        }

        val locationManager =
            getSystemService(LOCATION_SERVICE)
                    as LocationManager

        val gpsStatus =
            if (
                LocationManagerCompat
                    .isLocationEnabled(locationManager)
            ) {
                "Enabled"
            } else {
                "Disabled"
            }

        val notificationStatus =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

                val granted =
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED

                "\nNotifications: ${
                    if (granted) {
                        "granted"
                    } else {
                        "not granted"
                    }
                }"

            } else {
                ""
            }

        val detail =
            message?.let { "\n$it" } ?: ""

        binding.tvPermissionStatus.text =
            "Location permission: $permissionStatus\n" +
                    "GPS: $gpsStatus" +
                    notificationStatus +
                    detail
    }

    private fun hasNotificationListenerAccess(): Boolean {

        val enabledListeners =
            Settings.Secure.getString(
                contentResolver,
                KEY_ENABLED_NOTIFICATION_LISTENERS
            ) ?: return false

        val appListener =
            ComponentName(
                this,
                MessageLogCollector::class.java
            )

        return enabledListeners
            .split(':')
            .mapNotNull {
                ComponentName.unflattenFromString(it)
            }
            .contains(appListener)
    }

    private fun openNotificationAccessSettings() {

        try {

            startActivity(
                Intent(
                    Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                )
            )

        } catch (_: ActivityNotFoundException) {

            MonitoringConfigStore
                .setMessageNotificationLoggingEnabled(
                    this,
                    false
                )

            refreshMessageLoggingStatus(
                getString(
                    R.string.notification_settings_unavailable
                )
            )
        }
    }

    private fun refreshMessageLoggingStatus(
        message: String? = null
    ) {

        val hasAccess =
            hasNotificationListenerAccess()

        val loggingEnabled =
            MonitoringConfigStore
                .isMessageNotificationLoggingEnabled(this) &&
                    hasAccess

        if (!hasAccess) {
            MonitoringConfigStore
                .setMessageNotificationLoggingEnabled(
                    this,
                    false
                )
        }

        updatingMessageLoggingSwitch = true

        binding.switchMessageLogging.isChecked =
            loggingEnabled

        updatingMessageLoggingSwitch = false

        binding.tvMessageLoggingStatus.text =
            message ?: when {

                loggingEnabled ->
                    getString(
                        R.string.message_notification_logging_on
                    )

                hasAccess ->
                    getString(
                        R.string.notification_logging_off_but_access_granted
                    )

                else ->
                    getString(
                        R.string.message_notification_logging_off
                    )
            }
    }

    private fun formatPing(
        ping: LocationPingEntity
    ): String {

        val timestamp =
            DateTimeFormatter.ISO_INSTANT.format(
                Instant.ofEpochMilli(ping.timestamp)
            )

        val latitude =
            ping.latitude?.toString() ?: "N/A"

        val longitude =
            ping.longitude?.toString() ?: "N/A"

        val accuracy =
            ping.accuracyRadius
                ?.let { "$it m" }
                ?: "N/A"

        return "ID: ${ping.id} | UTC: $timestamp\n" +
                "Lat/Lng: $latitude, $longitude | " +
                "Accuracy: $accuracy\n" +
                "Signal: ${ping.signalQuality} | " +
                "Status: ${ping.status} | " +
                "Synced: ${ping.isSynced}"
    }

    private fun toggleBatteryMonitoringService() {

        if (batteryMonitoringEnabled) {

            startService(
                Intent(
                    this,
                    BatteryMonitoringService::class.java
                ).setAction(
                    BatteryMonitoringService
                        .ACTION_STOP_MONITORING
                )
            )

            batteryMonitoringEnabled = false
            updateBatteryMonitoringButton()

            refreshBatteryStatus(
                "Battery monitoring stopped."
            )

            return
        }

        val intervalMinutes =
            binding.etBatteryIntervalMinutes.text
                .toString()
                .trim()
                .toLongOrNull()

        if (
            intervalMinutes == null ||
            intervalMinutes !in 1L..10_080L
        ) {

            binding.etBatteryIntervalMinutes.error =
                "Enter an interval from 1 to 10080 minutes."

            return
        }

        binding.etBatteryIntervalMinutes.error = null

        try {

            BatteryMonitoringService
                .startOrUpdateSchedule(
                    this,
                    intervalMinutes
                )

            batteryMonitoringEnabled = true
            updateBatteryMonitoringButton()

            refreshBatteryStatus(
                "Battery monitoring started."
            )

        } catch (exception: Exception) {

            batteryMonitoringEnabled = false
            updateBatteryMonitoringButton()

            refreshBatteryStatus(
                "Unable to start battery monitoring: ${
                    exception.message ?: "unknown error"
                }"
            )
        }
    }

    private fun updateBatteryMonitoringButton() {

        binding.btnBatteryToggleService.text =
            if (batteryMonitoringEnabled) {
                "Stop Battery Monitoring"
            } else {
                "Start Battery Monitoring"
            }
    }

    private fun refreshBatteryStatus(
        message: String? = null
    ) {

        val state =
            if (batteryMonitoringEnabled) {
                "running"
            } else {
                "stopped"
            }

        val detail =
            message?.let { "\n$it" } ?: ""

        binding.tvBatteryStatus.text =
            "Battery monitoring: $state$detail"
    }

    private fun formatBatteryPing(
        ping: BatteryPingEntity
    ): String {

        val timestamp =
            DateTimeFormatter.ISO_INSTANT.format(
                Instant.ofEpochMilli(ping.timestamp)
            )

        val level =
            ping.levelPercent
                ?.let { "$it%" }
                ?: "N/A"

        val charging = when (ping.isCharging) {
            true ->
                "Charging (${ping.plugType})"

            false ->
                "Not charging"

            null ->
                "N/A"
        }

        val temp =
            ping.temperatureCelsius
                ?.let { "%.1f°C".format(it) }
                ?: "N/A"

        return "ID: ${ping.id} | UTC: $timestamp\n" +
                "Level: $level (${ping.levelCategory}) | " +
                "$charging\n" +
                "Health: ${ping.health ?: "N/A"} | " +
                "Temp: $temp | " +
                "Power save: " +
                "${ping.isPowerSaveMode ?: "N/A"}\n" +
                "Status: ${ping.status} | " +
                "Synced: ${ping.isSynced}"
    }

    private fun formatMessageNotificationLog(
        log: MessageNotificationLogEntity
    ): String {

        val timestamp =
            DateTimeFormatter.ISO_INSTANT.format(
                Instant.ofEpochMilli(log.timestamp)
            )

        return "$timestamp | ${log.sender}"
    }

    private companion object {

        const val KEY_ENABLED_NOTIFICATION_LISTENERS =
            "enabled_notification_listeners"

        const val OAUTH_REDIRECT_URI =
            "supervisorclient://oauth/callback"
    }

    private fun saveContactsSnapshot() {

        lifecycleScope.launch {

            binding.btnTestContacts.isEnabled = false

            try {
                val savedCount = withContext(Dispatchers.IO) {

                    // Step 1: Read contacts from Android
                    val collector = ContactsCollector(applicationContext)
                    val contacts = collector.collectContacts()

                    // Step 2: Convert them to database records
                    val parsedContacts = ContactsParser.parse(contacts).map {
                        it.copy(
                            enrollmentId = (application as SuperVisorApp)
                                .enrollmentStore
                                .get()
                                ?.enrollmentId
                        )
                    }

                    // Step 3: Access the Room database
                    val dao = (application as SuperVisorApp)
                        .database.contactDao()

                    // Step 4: Save the records
                    dao.replaceSnapshot(parsedContacts)
                    // Step 5: Read them back to verify
                    dao.getAllContacts().size
                }

                Log.d(
                    "SuperVisor",
                    "Contacts in database: $savedCount"
                )

                Toast.makeText(
                    this@MainActivity,
                    "Saved $savedCount contacts",
                    Toast.LENGTH_SHORT
                ).show()

            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("SuperVisor", "Contacts storage failed", e)

                Toast.makeText(
                    this@MainActivity,
                    "Contacts storage failed",
                    Toast.LENGTH_SHORT
                ).show()
            } finally {
                binding.btnTestContacts.isEnabled = true
            }
        }
    }

    private fun startSupervisorEnrollment() {
        if (
            BuildConfig.API_BASE_URL.isBlank() ||
            BuildConfig.SUPABASE_URL.isBlank() ||
            BuildConfig.SUPABASE_PUBLISHABLE_KEY.isBlank() ||
            BuildConfig.SUPABASE_OAUTH_PROVIDER.isBlank()
        ) {
            refreshEnrollmentStatus(getString(R.string.enrollment_config_missing))
            return
        }

        try {
            val pkce = Pkce.create()
            (application as SuperVisorApp).enrollmentStore
                .beginOAuth(pkce.state, pkce.verifier)
            val url = Pkce.authorizationUrl(
                supabaseUrl = BuildConfig.SUPABASE_URL,
                provider = BuildConfig.SUPABASE_OAUTH_PROVIDER,
                redirectUri = OAUTH_REDIRECT_URI,
                challenge = pkce.challenge,
                state = pkce.state
            )
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            refreshEnrollmentStatus("No browser is available for supervisor sign-in.")
        } catch (error: Exception) {
            Log.e("SuperVisor", "Unable to start enrollment", error)
            refreshEnrollmentStatus("Unable to start supervisor sign-in.")
        }
    }

    private fun handleEnrollmentCallback(intent: Intent) {
        val callback = intent.data ?: return
        if (
            callback.scheme != "supervisorclient" ||
            callback.host != "oauth" ||
            callback.path != "/callback"
        ) {
            return
        }

        lifecycleScope.launch {
            binding.btnEnrollDevice.isEnabled = false
            try {
                val store = (application as SuperVisorApp).enrollmentStore
                val pending = store.pendingOAuth()
                    ?: throw IllegalStateException("No pending OAuth enrollment")
                val returnedState = callback.getQueryParameter("state")
                if (returnedState != pending.state) {
                    throw IllegalStateException("OAuth callback state mismatch")
                }
                val error = callback.getQueryParameter("error_description")
                    ?: callback.getQueryParameter("error")
                if (error != null) {
                    throw IllegalStateException("OAuth failed: $error")
                }
                val authCode = callback.getQueryParameter("code")
                    ?: throw IllegalStateException("OAuth callback has no code")

                val client = SupervisorEnrollmentClient()
                val accessToken = withContext(Dispatchers.IO) {
                    client.exchangeOAuthCode(authCode, pending.verifier)
                }
                val result = withContext(Dispatchers.IO) {
                    client.enroll(
                        accessToken = accessToken,
                        deviceId = pending.deviceId,
                        displayName = "${Build.MANUFACTURER} ${Build.MODEL}"
                    )
                }
                val status = parseEnrollmentStatus(result.enrollment.status)
                store.completeEnrollment(
                    enrollmentId = result.enrollment.enrollmentId,
                    userId = result.enrollment.userId,
                    deviceId = result.enrollment.deviceId,
                    credential = result.credential,
                    status = status
                )
                if (status == DeviceEnrollmentStatus.ACTIVE) {
                    AppInstallCollectorStub(applicationContext)
                        .logAllInstalledApps()
                    WorkManager.getInstance(applicationContext).enqueue(
                        OneTimeWorkRequestBuilder<com.example.supervisor_client.workers.SyncWorker>()
                            .build()
                    )
                }
                refreshEnrollmentStatus()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                (application as SuperVisorApp).enrollmentStore.clearPendingOAuth()
                Log.e("SuperVisor", "Supervisor enrollment failed", exception)
                refreshEnrollmentStatus(getString(R.string.oauth_callback_error))
            } finally {
                binding.btnEnrollDevice.isEnabled = true
            }
        }
    }

    private fun parseEnrollmentStatus(value: String): DeviceEnrollmentStatus =
        when (value.lowercase()) {
            "active" -> DeviceEnrollmentStatus.ACTIVE
            "pending" -> DeviceEnrollmentStatus.PENDING
            "revoked" -> DeviceEnrollmentStatus.REVOKED
            else -> throw IllegalStateException("Unknown enrollment status: $value")
        }

    private fun refreshEnrollmentStatus(message: String? = null) {
        val enrollment = (application as SuperVisorApp).enrollmentStore.get()
        binding.tvEnrollmentStatus.text = message ?: when (enrollment?.status) {
            DeviceEnrollmentStatus.ACTIVE ->
                getString(R.string.device_enrollment_active)
            DeviceEnrollmentStatus.PENDING ->
                getString(R.string.device_enrollment_pending)
            DeviceEnrollmentStatus.REVOKED ->
                getString(R.string.device_enrollment_revoked)
            null -> getString(R.string.device_not_enrolled)
        }
        binding.btnEnrollDevice.text =
            if (enrollment == null) getString(R.string.enroll_device)
            else "Re-enroll device"
        binding.btnClearEnrollment.visibility =
            if (enrollment == null) android.view.View.GONE else android.view.View.VISIBLE
    }

}