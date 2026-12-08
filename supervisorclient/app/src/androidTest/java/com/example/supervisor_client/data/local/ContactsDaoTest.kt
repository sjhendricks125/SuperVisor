
package com.example.supervisor_client.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ContactsDaoTest {

    private lateinit var database: AppDatabase
    private lateinit var dao: ContactDao

    @Before
    fun setup() {
        val context =
            ApplicationProvider.getApplicationContext<Context>()

        database = Room.inMemoryDatabaseBuilder(
            context,
            AppDatabase::class.java
        ).build()

        dao = database.contactDao()
    }

    @After
    fun cleanup() {
        database.close()
    }

    @Test
    //DB-01
    fun insertsAndRetrievesContacts() = runBlocking {
        val contacts = listOf(
            ContactEntity(name = "Test One", phoneNumber = "111"),
            ContactEntity(name = "Test Two", phoneNumber = "222")
        )

        dao.insertContacts(contacts)

        val result = dao.getAllContacts()

        assertEquals(2, result.size)
        assertEquals("Test One", result[0].name)
        assertEquals("Test Two", result[1].name)
    }

    @Test
    //DB-02
    fun replacingSnapshotRemovesOldContacts() = runBlocking {
        dao.insertContacts(
            listOf(
                ContactEntity(name = "Old Contact", phoneNumber = "111")
            )
        )

        dao.replaceSnapshot(
            listOf(
                ContactEntity(name = "New Contact", phoneNumber = "222")
            )
        )

        val result = dao.getAllContacts()

        assertEquals(1, result.size)
        assertEquals("New Contact", result[0].name)
    }
}
