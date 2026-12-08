package com.example.supervisor_client.collectors.contacts

import org.junit.Assert
import org.junit.Test

class ContactsParserTest {

    @Test
    //UT-01
    fun parsesValidContact() {
        val contacts = listOf(
            ContactInfo("Test Person", "3175550100"),
        )

        val result = ContactsParser.parse(contacts)

        Assert.assertEquals(1, result.size)
        Assert.assertEquals("Test Person", result[0].name)
        Assert.assertEquals("3175550100", result[0].phoneNumber)
    }

    @Test
    //UT-02
    fun removesExtraWhitespace() {
        val contacts = listOf(
            ContactInfo("  Test Person  ", " 3175550100 "),
        )

        val result = ContactsParser.parse(contacts)

        Assert.assertEquals("Test Person", result[0].name)
        Assert.assertEquals("3175550100", result[0].phoneNumber)
    }
    //UT-03
    @Test
    fun skipsBlankPhoneNumber() {
        val contacts = listOf(
            ContactInfo("Test Person", ""),
        )

        val result = ContactsParser.parse(contacts)

        Assert.assertTrue(result.isEmpty())
    }
    //UT-04
    @Test
    fun skipsWhitespaceOnlyPhoneNumber() {
        val contacts = listOf(
            ContactInfo("Test Person", "   "),
        )

        val result = ContactsParser.parse(contacts)

        Assert.assertTrue(result.isEmpty())
    }
    //UT-05
    @Test
    fun handlesEmptyContactList() {
        val result = ContactsParser.parse(emptyList())

        Assert.assertTrue(result.isEmpty())
    }
    //UT-06
    @Test
    fun parsesMultipleContacts() {
        val contacts = listOf(
            ContactInfo("Person One", "1115550100"),
            ContactInfo("Person Two", "2225550100"),
            ContactInfo("Person Three", "3335550100"),
        )

        val result = ContactsParser.parse(contacts)

        Assert.assertEquals(3, result.size)
        Assert.assertEquals("Person One", result[0].name)
        Assert.assertEquals("Person Two", result[1].name)
        Assert.assertEquals("Person Three", result[2].name)
    }
}