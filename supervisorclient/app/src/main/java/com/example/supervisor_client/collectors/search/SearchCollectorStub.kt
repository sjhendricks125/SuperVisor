package com.example.supervisor_client.collectors.search

import android.content.Context
import com.example.supervisor_client.collectors.DataCollector
import com.example.supervisor_client.data.local.AppDatabase
import com.example.supervisor_client.data.local.SearchEntryDao
import com.example.supervisor_client.data.local.SearchEntryEntity

class SearchCollectorStub internal constructor(
    private val dataSource: SearchDataSource,
    private val dao: SearchEntryDao,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val heartbeatTimeoutMillis: Long = HEARTBEAT_TIMEOUT_MILLIS
) : DataCollector {
    constructor(context: Context, dao: SearchEntryDao) : this(
        AndroidSearchDataSource(context),
        dao
    )

    init {
        require(heartbeatTimeoutMillis > 0L)
    }

    /**
     * Called by [LocalVisitReceiver] whenever the extension posts.
     * An empty list is a heartbeat: it proves the extension is alive.
     */
    internal suspend fun recordVisits(visits: List<BrowserVisit>) {
        dataSource.recordHeartbeat(nowMillis())

        val entities = visits
            .filter { SearchSignalParser.isTrackableUrl(it.url) }
            .map(SearchSignalParser::createVisitEntity)

        persist(entities)
    }

    /**
     * Called by the periodic worker (like collectAndStorePing for location).
     * Stores an UNREACHABLE_* entry only when something is wrong; returns null when healthy.
     */
    suspend fun checkConnectionAndStore(): SearchEntryEntity? {
        val now = nowMillis()
        val lastHeartbeat = dataSource.lastExtensionHeartbeatMillis()

        val status = when {
            !dataSource.isFirefoxInstalled() ->
                SearchSignalParser.STATUS_BROWSER_NOT_INSTALLED

            lastHeartbeat == null || now - lastHeartbeat > heartbeatTimeoutMillis ->
                SearchSignalParser.STATUS_EXTENSION_DISCONNECTED

            else -> return null
        }

        val entity = SearchSignalParser.createUnreachableEntity(status, now)
        persist(listOf(entity))
        return entity
    }

    private suspend fun persist(entities: List<SearchEntryEntity>) {
        if (entities.isEmpty()) return
        try {
            dao.insertEntries(entities)
        } finally {
            dao.purgeEntriesOlderThan(
                AppDatabase.thirtyDayCutoffMillis(nowMillis())
            )
        }
    }

    private companion object {
        const val HEARTBEAT_TIMEOUT_MILLIS = 15 * 60_000L
    }
}