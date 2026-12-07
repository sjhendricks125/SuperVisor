package com.example.supervisor_client.data.local

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class InMemorySearchEntryDao : SearchEntryDao {
    val entries = mutableListOf<SearchEntryEntity>()
    var lastPurgeCutoff: Long? = null
    var failOnInsert = false

    private var nextId = 1L
    private val allEntries = MutableStateFlow<List<SearchEntryEntity>>(emptyList())

    override suspend fun insertEntry(entry: SearchEntryEntity): Long {
        if (failOnInsert) throw IllegalStateException("insert failed")
        val id = nextId++
        entries += entry.copy(id = id)
        publish()
        return id
    }

    override suspend fun insertEntries(entries: List<SearchEntryEntity>): List<Long> {
        if (failOnInsert) throw IllegalStateException("insert failed")
        return entries.map { insertEntry(it) }
    }

    override suspend fun getUnsyncedEntries(): List<SearchEntryEntity> =
        entries.filter { !it.isSynced }.sortedBy { it.timestamp }

    override suspend fun markEntriesAsSynced(ids: List<Long>) {
        for (i in entries.indices) {
            if (entries[i].id in ids) entries[i] = entries[i].copy(isSynced = true)
        }
        publish()
    }

    override fun getAllEntriesFlow(): Flow<List<SearchEntryEntity>> = allEntries

    override suspend fun purgeEntriesOlderThan(cutoffTimestamp: Long): Int {
        lastPurgeCutoff = cutoffTimestamp
        val before = entries.size
        entries.removeAll { it.timestamp < cutoffTimestamp }
        publish()
        return before - entries.size
    }

    private fun publish() {
        allEntries.value = entries.sortedByDescending { it.timestamp }
    }
}