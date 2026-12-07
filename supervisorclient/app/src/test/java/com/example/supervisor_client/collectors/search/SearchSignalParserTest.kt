package com.example.supervisor_client.collectors.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchSignalParserTest {
    @Test
    fun acceptsOnlyHttpAndHttpsUrls() {
        val cases = listOf(
            "https://example.com" to true,
            "http://example.com/path?q=1" to true,
            "about:blank" to false,
            "file:///sdcard/test.html" to false,
            "javascript:alert(1)" to false,
            "moz-extension://abc/page.html" to false,
            "content://media/external/1" to false,
            "ftp://example.com" to false,
            "example.com" to false,
            "" to false
        )

        cases.forEach { (url, expected) ->
            assertEquals(
                "Unexpected result for url=$url",
                expected,
                SearchSignalParser.isTrackableUrl(url)
            )
        }
    }

    @Test
    fun rejectsUrlsLongerThanTheLimitAtTheBoundary() {
        val prefix = "https://"
        val atLimit = prefix + "a".repeat(2048 - prefix.length)
        val overLimit = atLimit + "a"

        assertEquals(2048, atLimit.length)
        assertTrue(SearchSignalParser.isTrackableUrl(atLimit))
        assertFalse(SearchSignalParser.isTrackableUrl(overLimit))
    }

    @Test
    fun createsVisitRecordWithProvidedData() {
        val entity = SearchSignalParser.createVisitEntity(
            BrowserVisit(
                url = "https://example.com/page",
                title = "Example",
                visitedAtMillis = 1234L
            )
        )

        assertEquals(1234L, entity.timestamp)
        assertEquals("https://example.com/page", entity.url)
        assertEquals("Example", entity.title)
        assertEquals(SearchSignalParser.STATUS_SUCCESS, entity.status)
        assertFalse(entity.isSynced)
    }

    @Test
    fun keepsMissingTitleAsNull() {
        val entity = SearchSignalParser.createVisitEntity(
            BrowserVisit("https://example.com", null, 1L)
        )

        assertNull(entity.title)
    }

    @Test
    fun truncatesTitlesLongerThanTheLimit() {
        val entity = SearchSignalParser.createVisitEntity(
            BrowserVisit("https://example.com", "t".repeat(600), 1L)
        )

        assertEquals(512, entity.title!!.length)
    }

    @Test
    fun keepsTitleAtExactlyTheLimit() {
        val title = "t".repeat(512)
        val entity = SearchSignalParser.createVisitEntity(
            BrowserVisit("https://example.com", title, 1L)
        )

        assertEquals(title, entity.title)
    }

    @Test
    fun createsUnreachableRecordsWithBlankBrowsingData() {
        val statuses = listOf(
            SearchSignalParser.STATUS_BROWSER_NOT_INSTALLED,
            SearchSignalParser.STATUS_EXTENSION_DISCONNECTED,
            SearchSignalParser.STATUS_ERROR
        )

        statuses.forEach { status ->
            val entity = SearchSignalParser.createUnreachableEntity(
                status = status,
                timestampMillis = 5678L
            )

            assertEquals(status, entity.status)
            assertEquals(5678L, entity.timestamp)
            assertNull(entity.url)
            assertNull(entity.title)
            assertFalse(entity.isSynced)
        }
    }
}