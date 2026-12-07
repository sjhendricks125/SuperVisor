package com.example.supervisor_client.collectors.search

import com.example.supervisor_client.data.local.AppDatabase
import com.example.supervisor_client.data.local.InMemorySearchEntryDao
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchCollectorStubTest {
    @Test
    fun storesVisitsWithTheirOwnTimestamps() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource()

        collector(source, dao).recordVisits(
            listOf(
                BrowserVisit("https://a.example", "A", NOW - 2_000L),
                BrowserVisit("https://b.example", null, NOW - 1_000L)
            )
        )

        assertEquals(
            listOf(
                Triple("https://a.example", "A", NOW - 2_000L),
                Triple("https://b.example", null, NOW - 1_000L)
            ),
            dao.entries.map { Triple(it.url, it.title, it.timestamp) }
        )
        assertTrue(dao.entries.all { it.status == SearchSignalParser.STATUS_SUCCESS })
        assertTrue(dao.entries.all { !it.isSynced })
    }

    @Test
    fun skipsUrlsThatAreNotHttpOrHttps() = runTest {
        val dao = InMemorySearchEntryDao()

        collector(FakeSearchDataSource(), dao).recordVisits(
            listOf(
                BrowserVisit("about:blank", null, NOW - 3_000L),
                BrowserVisit("https://keep.example", "Keep", NOW - 2_000L),
                BrowserVisit("file:///sdcard/x.html", null, NOW - 1_000L)
            )
        )

        assertEquals(listOf("https://keep.example"), dao.entries.map { it.url })
    }

    @Test
    fun recordsHeartbeatEvenWhenThereAreNoVisits() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource()

        collector(source, dao).recordVisits(emptyList())

        assertEquals(NOW, source.heartbeat)
        assertEquals(1, source.heartbeatCount)
        assertTrue(dao.entries.isEmpty())
    }

    @Test
    fun doesNotInsertOrPurgeWhenNothingIsTrackable() = runTest {
        val dao = InMemorySearchEntryDao()

        collector(FakeSearchDataSource(), dao).recordVisits(
            listOf(BrowserVisit("about:blank", null, 1L))
        )

        assertTrue(dao.entries.isEmpty())
        assertNull(dao.lastPurgeCutoff)
    }

    @Test
    fun purgesRowsUsingTheThirtyDayCutoffAfterStoring() = runTest {
        val dao = InMemorySearchEntryDao()

        collector(FakeSearchDataSource(), dao).recordVisits(
            listOf(BrowserVisit("https://example.com", null, NOW))
        )

        assertEquals(
            NOW - AppDatabase.RETENTION_PERIOD_MILLIS,
            dao.lastPurgeCutoff
        )
    }

    @Test
    fun removesStoredVisitsOlderThanTheRetentionPeriod() = runTest {
        val dao = InMemorySearchEntryDao()
        val old = NOW - AppDatabase.RETENTION_PERIOD_MILLIS - 1L

        collector(FakeSearchDataSource(), dao).recordVisits(
            listOf(
                BrowserVisit("https://old.example", null, old),
                BrowserVisit("https://new.example", null, NOW)
            )
        )

        assertEquals(listOf("https://new.example"), dao.entries.map { it.url })
    }

    @Test
    fun stillPurgesWhenInsertFails() = runTest {
        val dao = InMemorySearchEntryDao().apply { failOnInsert = true }

        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking {
                collector(FakeSearchDataSource(), dao).recordVisits(
                    listOf(BrowserVisit("https://example.com", null, NOW))
                )
            }
        }

        assertEquals(
            NOW - AppDatabase.RETENTION_PERIOD_MILLIS,
            dao.lastPurgeCutoff
        )
    }

    @Test
    fun recordsBrowserNotInstalled() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource(firefoxInstalled = false)

        val result = collector(source, dao).checkConnectionAndStore()

        assertEquals(SearchSignalParser.STATUS_BROWSER_NOT_INSTALLED, result!!.status)
        assertStoredUnreachable(dao, result)
    }

    @Test
    fun browserNotInstalledTakesPriorityOverAFreshHeartbeat() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource(firefoxInstalled = false, heartbeat = NOW)

        val result = collector(source, dao).checkConnectionAndStore()

        assertEquals(SearchSignalParser.STATUS_BROWSER_NOT_INSTALLED, result!!.status)
    }

    @Test
    fun recordsDisconnectedWhenThereHasNeverBeenAHeartbeat() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource(heartbeat = null)

        val result = collector(source, dao).checkConnectionAndStore()

        assertEquals(SearchSignalParser.STATUS_EXTENSION_DISCONNECTED, result!!.status)
        assertStoredUnreachable(dao, result)
    }

    @Test
    fun recordsDisconnectedWhenTheHeartbeatIsStale() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource(heartbeat = NOW - TIMEOUT - 1L)

        val result = collector(source, dao).checkConnectionAndStore()

        assertEquals(SearchSignalParser.STATUS_EXTENSION_DISCONNECTED, result!!.status)
        assertStoredUnreachable(dao, result)
    }

    @Test
    fun heartbeatExactlyAtTheTimeoutIsStillHealthy() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource(heartbeat = NOW - TIMEOUT)

        val result = collector(source, dao).checkConnectionAndStore()

        assertNull(result)
        assertTrue(dao.entries.isEmpty())
    }

    @Test
    fun storesNothingWhenFirefoxIsInstalledAndHeartbeatIsFresh() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource(heartbeat = NOW - 1_000L)

        val result = collector(source, dao).checkConnectionAndStore()

        assertNull(result)
        assertTrue(dao.entries.isEmpty())
        assertNull(dao.lastPurgeCutoff)
    }

    @Test
    fun healthCheckPurgesUsingTheThirtyDayCutoffWhenItStoresARow() = runTest {
        val dao = InMemorySearchEntryDao()

        collector(FakeSearchDataSource(heartbeat = null), dao).checkConnectionAndStore()

        assertEquals(
            NOW - AppDatabase.RETENTION_PERIOD_MILLIS,
            dao.lastPurgeCutoff
        )
    }

    @Test
    fun recordingVisitsMakesALaterHealthCheckHealthy() = runTest {
        val dao = InMemorySearchEntryDao()
        val source = FakeSearchDataSource(heartbeat = null)
        val collector = collector(source, dao)

        collector.recordVisits(emptyList())
        val result = collector.checkConnectionAndStore()

        assertNull(result)
    }

    // ---------- construction ----------

    @Test
    fun rejectsNonPositiveHeartbeatTimeouts() {
        listOf(0L, -1L).forEach { timeout ->
            assertThrows(IllegalArgumentException::class.java) {
                collector(
                    FakeSearchDataSource(),
                    InMemorySearchEntryDao(),
                    timeoutMillis = timeout
                )
            }
        }
    }

    // ---------- helpers ----------

    private fun collector(
        source: FakeSearchDataSource,
        dao: InMemorySearchEntryDao,
        timeoutMillis: Long = TIMEOUT
    ) = SearchCollectorStub(
        dataSource = source,
        dao = dao,
        nowMillis = { NOW },
        heartbeatTimeoutMillis = timeoutMillis
    )

    private fun assertStoredUnreachable(
        dao: InMemorySearchEntryDao,
        result: com.example.supervisor_client.data.local.SearchEntryEntity
    ) {
        assertNotNull(result)
        assertEquals(result, dao.entries.single().copy(id = result.id))
        assertEquals(NOW, result.timestamp)
        assertNull(result.url)
        assertNull(result.title)
        assertFalse(result.isSynced)
    }

    private class FakeSearchDataSource(
        private val firefoxInstalled: Boolean = true,
        var heartbeat: Long? = null
    ) : SearchDataSource {
        var heartbeatCount = 0
            private set

        override fun isFirefoxInstalled(): Boolean = firefoxInstalled

        override fun lastExtensionHeartbeatMillis(): Long? = heartbeat

        override fun recordHeartbeat(nowMillis: Long) {
            heartbeat = nowMillis
            heartbeatCount++
        }
    }

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val TIMEOUT = 15 * 60_000L
    }
}