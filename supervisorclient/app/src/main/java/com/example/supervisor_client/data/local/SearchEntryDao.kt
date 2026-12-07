package com.example.supervisor_client.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SearchEntryDao {
    @Insert
    suspend fun insertEntry(entry: SearchEntryEntity): Long

    @Insert
    suspend fun insertEntries(entries: List<SearchEntryEntity>): List<Long>

    @Query("SELECT * FROM search_entries WHERE isSynced = 0 ORDER BY timestamp ASC")
    suspend fun getUnsyncedEntries(): List<SearchEntryEntity>

    @Query("UPDATE search_entries SET isSynced = 1 WHERE id IN (:ids)")
    suspend fun markEntriesAsSynced(ids: List<Long>)

    @Query("SELECT * FROM search_entries ORDER BY timestamp DESC")
    fun getAllEntriesFlow(): Flow<List<SearchEntryEntity>>

    @Query("DELETE FROM search_entries WHERE timestamp < :cutoffTimestamp")
    suspend fun purgeEntriesOlderThan(cutoffTimestamp: Long): Int
}