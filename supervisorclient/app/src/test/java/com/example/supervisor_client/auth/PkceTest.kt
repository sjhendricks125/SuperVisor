package com.example.supervisor_client.auth

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

class PkceTest {
    @Test
    fun `PKCE values are high entropy and URL safe`() {
        val first = Pkce.create()
        val second = Pkce.create()

        assertTrue(first.verifier.matches(Regex("[A-Za-z0-9_-]+")))
        assertTrue(first.verifier.length >= 43)
        assertNotEquals(first.verifier, second.verifier)
        assertTrue(first.challenge.matches(Regex("[A-Za-z0-9_-]+")))
        assertNotEquals(first.challenge, first.verifier)
    }

    @Test
    fun `authorization URL configures provider PKCE and app callback state`() {
        val url = Pkce.authorizationUrl(
            supabaseUrl = "https://example.supabase.co/",
            provider = "configured-provider",
            redirectUri = "supervisorclient://oauth/callback",
            challenge = "challenge-value",
            state = "state-value"
        )

        assertTrue(url.startsWith("https://example.supabase.co/auth/v1/authorize?"))
        assertTrue(url.contains("provider=configured-provider"))
        assertTrue(url.contains("code_challenge=challenge-value"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(
            URLDecoder.decode(url, StandardCharsets.UTF_8)
                .contains("supervisorclient://oauth/callback?state=state-value")
        )
    }
}
