package com.example.supervisor_client.collectors.search

import com.example.supervisor_client.data.local.SearchEntryEntity

object SearchSignalParser {
    const val STATUS_SUCCESS = "SUCCESS"
    const val STATUS_BROWSER_NOT_INSTALLED = "UNREACHABLE_BROWSER_NOT_INSTALLED"
    const val STATUS_EXTENSION_DISCONNECTED = "UNREACHABLE_EXTENSION_DISCONNECTED"
    const val STATUS_ERROR = "UNREACHABLE_ERROR"

    private const val MAX_URL_LENGTH = 2048
    private const val MAX_TITLE_LENGTH = 512

    fun isTrackableUrl(url: String): Boolean =
        url.length <= MAX_URL_LENGTH &&
                (url.startsWith("http://") || url.startsWith("https://"))

    internal fun createVisitEntity(visit: BrowserVisit): SearchEntryEntity =
        SearchEntryEntity(
            timestamp = visit.visitedAtMillis,
            url = visit.url,
            title = visit.title?.take(MAX_TITLE_LENGTH),
            status = STATUS_SUCCESS
        )

    fun createUnreachableEntity(
        status: String,
        timestampMillis: Long = System.currentTimeMillis()
    ): SearchEntryEntity = SearchEntryEntity(
        timestamp = timestampMillis,
        url = null,
        title = null,
        status = status,
        isSynced = false
    )
}