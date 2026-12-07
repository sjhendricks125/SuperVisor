package com.example.supervisor_client.auth

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class PkceValues(
    val verifier: String,
    val challenge: String,
    val state: String
)

object Pkce {
    private const val VERIFIER_BYTES = 32

    fun create(): PkceValues {
        val random = SecureRandom()
        val verifier = base64Url(randomBytes(random, VERIFIER_BYTES))
        val state = base64Url(randomBytes(random, VERIFIER_BYTES))
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        return PkceValues(
            verifier = verifier,
            challenge = base64Url(digest),
            state = state
        )
    }

    fun authorizationUrl(
        supabaseUrl: String,
        provider: String,
        redirectUri: String,
        challenge: String,
        state: String
    ): String {
        require(supabaseUrl.isNotBlank())
        require(provider.isNotBlank())
        val stateRedirect = "$redirectUri?state=${encode(state)}"
        return buildString {
            append(supabaseUrl.trimEnd('/'))
            append("/auth/v1/authorize?provider=")
            append(encode(provider))
            append("&redirect_to=")
            append(encode(stateRedirect))
            append("&code_challenge=")
            append(encode(challenge))
            append("&code_challenge_method=S256")
        }
    }

    private fun randomBytes(random: SecureRandom, size: Int): ByteArray =
        ByteArray(size).also(random::nextBytes)

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
}
