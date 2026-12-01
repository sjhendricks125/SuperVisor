
package com.example.supervisor_client.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction

@Dao
abstract class ContactDao {

    @Insert
    abstract suspend fun insertContacts(
        contacts: List<ContactEntity>
    )

    @Query("SELECT * FROM contacts ORDER BY name")
    abstract suspend fun getAllContacts(): List<ContactEntity>

    @Query("DELETE FROM contacts")
    abstract suspend fun deleteAllContacts()

    @Transaction
    open suspend fun replaceSnapshot(
        contacts: List<ContactEntity>
    ) {
        deleteAllContacts()
        insertContacts(contacts)
    }
}
