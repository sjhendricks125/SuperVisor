package com.example.supervisor_client.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "search_entries")
data class SearchEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val url: String?,
    val title: String?,
    val status: String,
    val isSynced: Boolean = false
)