package com.example.supervisor_client.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchEntryDaoTest {
    private lateinit var context: Context
    private lateinit var database: AppDatabase

    @Before
    fun createDatabase() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(
            context,
            AppDatabase::class.java
        ).allowMainThreadQueries().build()
    }

    @After
    fun closeDatabase() {
        database.close()
        context.deleteDatabase(RESTART_TEST_DATABASE_NAME)
    }

    @Test
    fun insertEntryReturnsGeneratedIdsAndStoresTheRow() = runBlocking {
        val dao = database.searchEntryDao()

        val firstId = dao.insertEntry(entry(timestamp = 10L, url = "https://a.example"))
        val secondId = dao.insertEntry(entry(timestamp = 20L, url = "https://b.example"))

        assertTrue(firstId > 0L)
        assertTrue(secondId > firstId)

        val stored = dao.getAllEntriesFlow().first().associateBy { it.id }
        assertEquals("https://a.example", stored.getValue(firstId).url)
        assertEquals("https://b.example", stored.getValue(secondId).url)
    }

    @Test
    fun insertEntriesStoresEveryRowAndReturnsOneIdPerRow() = runBlocking {
        val dao = database.searchEntryDao()

        val ids = dao.insertEntries(
            listOf(
                entry(timestamp = 10L),
                entry(timestamp = 20L),
                entry(timestamp = 30L)
            )
        )

        assertEquals(3, ids.size)
        assertEquals(3, ids.toSet().size)
        assertEquals(
            listOf(30L, 20L, 10L),
            dao.getAllEntriesFlow().first().map { it.timestamp }
        )
    }

    @Test
    fun nullableFieldsRoundTripAsNull() = runBlocking {
        val dao = database.searchEntryDao()
        dao.insertEntry(
            entry(
                timestamp = 1L,
                url = null,
                title = null,
                status = SEARCH_STATUS_DISCONNECTED
            )
        )

        val stored = dao.getAllEntriesFlow().first().single()

        assertNull(stored.url)
        assertNull(stored.title)
        assertEquals(SEARCH_STATUS_DISCONNECTED, stored.status)
    }

    @Test
    fun purgeRemovesOnlyRowsStrictlyOlderThanCutoff() = runBlocking {
        val dao = database.searchEntryDao()
        val cutoff = 30_000L
        dao.insertEntry(entry(timestamp = cutoff - 1L))
        dao.insertEntry(entry(timestamp = cutoff))
        dao.insertEntry(entry(timestamp = cutoff + 1L))

        assertEquals(1, dao.purgeEntriesOlderThan(cutoff))

        assertEquals(
            listOf(cutoff + 1L, cutoff),
            dao.getAllEntriesFlow().first().map { it.timestamp }
        )
    }

    @Test
    fun purgeReturnsZeroWhenNothingIsOldEnough() = runBlocking {
        val dao = database.searchEntryDao()
        dao.insertEntry(entry(timestamp = 100L))

        assertEquals(0, dao.purgeEntriesOlderThan(100L))
        assertEquals(1, dao.getAllEntriesFlow().first().size)
    }

    @Test
    fun unsyncedRowsAreOrderedAndOnlySelectedRowsAreMarkedSynced() = runBlocking {
        val dao = database.searchEntryDao()
        dao.insertEntry(entry(timestamp = 20L))
        dao.insertEntry(entry(timestamp = 10L))
        dao.insertEntry(entry(timestamp = 30L, isSynced = true))

        val unsyncedBeforeUpdate = dao.getUnsyncedEntries()
        assertEquals(listOf(10L, 20L), unsyncedBeforeUpdate.map { it.timestamp })

        dao.markEntriesAsSynced(listOf(unsyncedBeforeUpdate.first().id))

        assertEquals(listOf(20L), dao.getUnsyncedEntries().map { it.timestamp })
        assertEquals(
            listOf(30L, 20L, 10L),
            dao.getAllEntriesFlow().first().map { it.timestamp }
        )
    }

    @Test
    fun markingAnEmptyListLeavesEveryRowUnsynced() = runBlocking {
        val dao = database.searchEntryDao()
        dao.insertEntries(listOf(entry(timestamp = 1L), entry(timestamp = 2L)))

        dao.markEntriesAsSynced(emptyList())

        assertEquals(2, dao.getUnsyncedEntries().size)
    }

    @Test
    fun committedUnsyncedRowsSurviveDatabaseCloseAndReopen() = runBlocking {
        context.deleteDatabase(RESTART_TEST_DATABASE_NAME)
        val firstDatabase = Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            RESTART_TEST_DATABASE_NAME
        ).allowMainThreadQueries().build()

        firstDatabase.searchEntryDao().insertEntry(
            entry(timestamp = 123L, url = "https://persist.example")
        )
        firstDatabase.close()

        val reopenedDatabase = Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            RESTART_TEST_DATABASE_NAME
        ).allowMainThreadQueries().build()

        try {
            val stored = reopenedDatabase.searchEntryDao().getUnsyncedEntries()
            assertEquals(listOf(123L), stored.map { it.timestamp })
            assertEquals("https://persist.example", stored.single().url)
            assertEquals(1, stored.size)
        } finally {
            reopenedDatabase.close()
        }
    }

    private fun entry(
        timestamp: Long,
        url: String? = "https://example.com",
        title: String? = "Example",
        status: String = "SUCCESS",
        isSynced: Boolean = false
    ) = SearchEntryEntity(
        timestamp = timestamp,
        url = url,
        title = title,
        status = status,
        isSynced = isSynced
    )

    private companion object {
        const val RESTART_TEST_DATABASE_NAME = "search-entries-restart-test.db"
        const val SEARCH_STATUS_DISCONNECTED = "UNREACHABLE_EXTENSION_DISCONNECTED"
    }
}