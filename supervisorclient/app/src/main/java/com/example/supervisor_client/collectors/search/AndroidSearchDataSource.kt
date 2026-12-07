package com.example.supervisor_client.collectors.search

import android.content.Context
import android.content.pm.PackageManager

internal class AndroidSearchDataSource(context: Context) : SearchDataSource {
    private val context = context.applicationContext

    private val prefs by lazy {
        this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    override fun isFirefoxInstalled(): Boolean = FIREFOX_PACKAGES.any { packageName ->
        try {
            context.packageManager.getPackageInfo(packageName, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    override fun lastExtensionHeartbeatMillis(): Long? =
        prefs.getLong(KEY_HEARTBEAT, NO_HEARTBEAT).takeIf { it != NO_HEARTBEAT }

    override fun recordHeartbeat(nowMillis: Long) {
        prefs.edit().putLong(KEY_HEARTBEAT, nowMillis).apply()
    }

    private companion object {
        const val PREFS_NAME = "search_collector"
        const val KEY_HEARTBEAT = "last_extension_heartbeat"
        const val NO_HEARTBEAT = -1L

        val FIREFOX_PACKAGES = listOf(
            "org.mozilla.firefox",
            "org.mozilla.firefox_beta",
            "org.mozilla.fenix"
        )
    }
}