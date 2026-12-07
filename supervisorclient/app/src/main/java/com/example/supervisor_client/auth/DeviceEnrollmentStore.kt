package com.example.supervisor_client.auth

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

enum class DeviceEnrollmentStatus {
    ACTIVE,
    PENDING,
    REVOKED
}

data class DeviceEnrollment(
    val enrollmentId: String,
    val userId: String,
    val deviceId: String,
    val credential: String,
    val status: DeviceEnrollmentStatus
)

data class PendingOAuthEnrollment(
    val state: String,
    val verifier: String,
    val deviceId: String
)

fun DeviceEnrollment.owns(rowEnrollmentId: String?): Boolean =
    enrollmentId == rowEnrollmentId

internal interface EnrollmentStorage {
    fun getString(key: String): String?
    fun getLong(key: String, defaultValue: Long = 0L): Long
    fun update(
        strings: Map<String, String> = emptyMap(),
        longs: Map<String, Long> = emptyMap(),
        removals: Set<String> = emptySet()
    )
}

class DeviceEnrollmentStore internal constructor(
    private val storage: EnrollmentStorage
) {
    fun beginOAuth(state: String, verifier: String): String {
        val deviceId = storage.getString(KEY_PENDING_DEVICE_ID)
            ?: java.util.UUID.randomUUID().toString()
        storage.update(
            strings = mapOf(
                KEY_PENDING_STATE to state,
                KEY_PENDING_VERIFIER to verifier,
                KEY_PENDING_DEVICE_ID to deviceId
            )
        )
        return deviceId
    }

    fun pendingOAuth(): PendingOAuthEnrollment? {
        val state = storage.getString(KEY_PENDING_STATE) ?: return null
        val verifier = storage.getString(KEY_PENDING_VERIFIER) ?: return null
        val deviceId = storage.getString(KEY_PENDING_DEVICE_ID) ?: return null
        return PendingOAuthEnrollment(state, verifier, deviceId)
    }

    fun completeEnrollment(
        enrollmentId: String,
        userId: String,
        deviceId: String,
        credential: String,
        status: DeviceEnrollmentStatus
    ): DeviceEnrollment {
        storage.update(
            strings = mapOf(
                KEY_ENROLLMENT_ID to enrollmentId,
                KEY_USER_ID to userId,
                KEY_DEVICE_ID to deviceId,
                KEY_CREDENTIAL to credential,
                KEY_STATUS to status.name
            ),
            removals = PENDING_KEYS
        )
        return requireNotNull(get())
    }

    fun get(): DeviceEnrollment? {
        val enrollmentId = storage.getString(KEY_ENROLLMENT_ID) ?: return null
        val userId = storage.getString(KEY_USER_ID) ?: return null
        val deviceId = storage.getString(KEY_DEVICE_ID) ?: return null
        val credential = storage.getString(KEY_CREDENTIAL) ?: return null
        val statusName = storage.getString(KEY_STATUS) ?: return null
        val status = try {
            DeviceEnrollmentStatus.valueOf(statusName)
        } catch (error: IllegalArgumentException) {
            throw IOException("Enrollment status is invalid", error)
        }
        return DeviceEnrollment(
            enrollmentId = enrollmentId,
            userId = userId,
            deviceId = deviceId,
            credential = credential,
            status = status
        )
    }

    fun markRevoked() {
        if (get() != null) {
            storage.update(
                strings = mapOf(
                    KEY_STATUS to DeviceEnrollmentStatus.REVOKED.name
                )
            )
        }
    }

    fun markPending() {
        if (get() != null) {
            storage.update(
                strings = mapOf(
                    KEY_STATUS to DeviceEnrollmentStatus.PENDING.name
                )
            )
        }
    }

    fun markActive() {
        if (get() != null) {
            storage.update(
                strings = mapOf(
                    KEY_STATUS to DeviceEnrollmentStatus.ACTIVE.name
                )
            )
        }
    }

    fun clear() {
        storage.update(
            removals = PERSISTED_ENROLLMENT_KEYS + PENDING_KEYS
        )
    }

    fun clearPendingOAuth() {
        storage.update(removals = PENDING_KEYS)
    }

    companion object {
        const val PREFERENCES_NAME = "supervisor_enrollment"

        private const val KEY_PENDING_STATE = "pending_state"
        private const val KEY_PENDING_VERIFIER = "pending_verifier"
        private const val KEY_PENDING_DEVICE_ID = "pending_device_id"
        private const val KEY_ENROLLMENT_ID = "enrollment_id"
        private const val KEY_USER_ID = "user_id"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_CREDENTIAL = "credential"
        private const val KEY_STATUS = "status"
        private val PENDING_KEYS = setOf(
            KEY_PENDING_STATE,
            KEY_PENDING_VERIFIER,
            KEY_PENDING_DEVICE_ID
        )
        private val PERSISTED_ENROLLMENT_KEYS = setOf(
            KEY_ENROLLMENT_ID,
            KEY_USER_ID,
            KEY_DEVICE_ID,
            KEY_CREDENTIAL,
            KEY_STATUS
        )

        fun create(context: Context): DeviceEnrollmentStore {
            return DeviceEnrollmentStore(KeystoreEnrollmentStorage(context))
        }
    }
}

private class KeystoreEnrollmentStorage(
    context: Context
) : EnrollmentStorage {
    private val preferences: SharedPreferences = context.getSharedPreferences(
        DeviceEnrollmentStore.PREFERENCES_NAME,
        Context.MODE_PRIVATE
    )

    override fun getString(key: String): String? {
        val stored = preferences.getString(key, null) ?: return null
        return decrypt(stored)
    }

    override fun getLong(key: String, defaultValue: Long): Long {
        val value = getString(key) ?: return defaultValue
        return value.toLongOrNull()
            ?: throw IOException("Encrypted enrollment value is invalid")
    }

    override fun update(
        strings: Map<String, String>,
        longs: Map<String, Long>,
        removals: Set<String>
    ) {
        val encrypted = strings.mapValues { (_, value) -> encrypt(value) } +
            longs.mapValues { (_, value) -> encrypt(value.toString()) }
        val editor = preferences.edit()
        encrypted.forEach { (key, value) -> editor.putString(key, value) }
        removals.forEach(editor::remove)
        commit(editor)
    }

    private fun commit(editor: SharedPreferences.Editor) {
        if (!editor.commit()) {
            throw IOException("Unable to persist encrypted enrollment state")
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) {
            return existing
        }

        val parameterSpec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEY_STORE
        ).apply {
            init(parameterSpec)
        }.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return listOf(
            STORAGE_VERSION,
            Base64.getEncoder().encodeToString(cipher.iv),
            Base64.getEncoder().encodeToString(encrypted)
        ).joinToString(":")
    }

    private fun decrypt(value: String): String {
        val parts = value.split(':', limit = 3)
        if (parts.size != 3 || parts[0] != STORAGE_VERSION) {
            throw IOException("Enrollment storage format is invalid")
        }
        val iv = try {
            Base64.getDecoder().decode(parts[1])
        } catch (error: IllegalArgumentException) {
            throw IOException("Enrollment IV is invalid", error)
        }
        val encrypted = try {
            Base64.getDecoder().decode(parts[2])
        } catch (error: IllegalArgumentException) {
            throw IOException("Enrollment value is invalid", error)
        }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(encrypted).toString(Charsets.UTF_8)
    }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "supervisor_device_enrollment"
        const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        const val STORAGE_VERSION = "v1"
        const val GCM_TAG_BITS = 128
    }
}
