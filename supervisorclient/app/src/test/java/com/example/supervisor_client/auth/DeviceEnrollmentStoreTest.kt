package com.example.supervisor_client.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceEnrollmentStoreTest {
    @Test
    fun `oauth state survives reads before completion`() {
        val store = DeviceEnrollmentStore(FakeEnrollmentStorage())

        store.beginOAuth("state-1", "verifier-1")

        val pending = store.pendingOAuth()
        assertEquals("state-1", pending?.state)
        assertEquals("verifier-1", pending?.verifier)
        requireNotNull(pending?.deviceId)
    }

    @Test
    fun `a different enrollment replaces the credential but owns only its rows`() {
        val store = DeviceEnrollmentStore(FakeEnrollmentStorage())
        store.completeEnrollment(
            enrollmentId = "enrollment-1",
            userId = "user-1",
            deviceId = "device-1",
            credential = "credential-1",
            status = DeviceEnrollmentStatus.ACTIVE
        )

        store.completeEnrollment(
            enrollmentId = "enrollment-2",
            userId = "user-2",
            deviceId = "device-1",
            credential = "credential-2",
            status = DeviceEnrollmentStatus.ACTIVE
        )

        val current = requireNotNull(store.get())
        assertEquals("credential-2", current.credential)
        assertEquals(true, current.owns("enrollment-2"))
        assertEquals(false, current.owns("enrollment-1"))
        assertEquals(false, current.owns(null))
    }

    @Test
    fun `credential rotation for the same enrollment retains ownership`() {
        val store = DeviceEnrollmentStore(FakeEnrollmentStorage())
        store.completeEnrollment(
            enrollmentId = "enrollment-1",
            userId = "user-1",
            deviceId = "device-1",
            credential = "credential-1",
            status = DeviceEnrollmentStatus.ACTIVE
        )

        store.completeEnrollment(
            enrollmentId = "enrollment-1",
            userId = "user-1",
            deviceId = "device-1",
            credential = "credential-2",
            status = DeviceEnrollmentStatus.ACTIVE
        )

        assertEquals(true, store.get()?.owns("enrollment-1"))
    }

    @Test
    fun `revocation and clearing are explicit`() {
        val store = DeviceEnrollmentStore(FakeEnrollmentStorage())
        store.completeEnrollment(
            enrollmentId = "enrollment-1",
            userId = "user-1",
            deviceId = "device-1",
            credential = "credential-1",
            status = DeviceEnrollmentStatus.ACTIVE
        )

        store.markRevoked()
        assertEquals(DeviceEnrollmentStatus.REVOKED, store.get()?.status)

        store.markActive()
        assertEquals(DeviceEnrollmentStatus.ACTIVE, store.get()?.status)

        store.clear()
        assertNull(store.get())
    }
}

private class FakeEnrollmentStorage : EnrollmentStorage {
    private val strings = mutableMapOf<String, String>()
    private val longs = mutableMapOf<String, Long>()

    override fun getString(key: String): String? = strings[key]

    override fun getLong(key: String, defaultValue: Long): Long =
        longs[key] ?: defaultValue

    override fun update(
        strings: Map<String, String>,
        longs: Map<String, Long>,
        removals: Set<String>
    ) {
        this.strings.putAll(strings)
        this.longs.putAll(longs)
        removals.forEach {
            this.strings.remove(it)
            this.longs.remove(it)
        }
    }
}
