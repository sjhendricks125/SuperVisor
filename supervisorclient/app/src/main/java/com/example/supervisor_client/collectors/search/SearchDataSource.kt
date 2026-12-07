package com.example.supervisor_client.collectors.search

internal data class BrowserVisit(
    val url: String,
    val title: String?,
    val visitedAtMillis: Long
)

internal interface SearchDataSource {
    fun isFirefoxInstalled(): Boolean

    fun lastExtensionHeartbeatMillis(): Long?

    fun recordHeartbeat(nowMillis: Long)
}