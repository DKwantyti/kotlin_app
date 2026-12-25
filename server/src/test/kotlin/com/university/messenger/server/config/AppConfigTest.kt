package com.university.messenger.server.config

import com.university.messenger.server.persistence.MemoryMailRepository
import com.university.messenger.server.persistence.SecretRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AppConfigTest {
    @Test
    fun missingJwtSecretIsGeneratedOnceAndReusedAfterRestart() {
        val stored = MemorySecrets()
        val first = AppConfig.fromEnv(emptyMap<String, String>()::get).jwtSecret(stored)
        val afterRestart = AppConfig.fromEnv(mapOf("JWT_SECRET" to "  ")::get).jwtSecret(stored)
        assertEquals(first, afterRestart)
        assertTrue(first.length >= 32)
        assertNotEquals("dev-secret-change-me", first)
        assertNotEquals(first, AppConfig.fromEnv(emptyMap<String, String>()::get).jwtSecret(MemorySecrets()))
    }

    @Test
    fun providedJwtSecretIsUsedAsIs() {
        val secret = "s".repeat(32)
        val stored = MemorySecrets()
        assertEquals(secret, AppConfig.fromEnv(mapOf("JWT_SECRET" to secret)::get).jwtSecret(stored))
        assertTrue(stored.values.isEmpty())
    }

    @Test
    fun shortJwtSecretFails() {
        assertThrows<IllegalArgumentException> { AppConfig.fromEnv(mapOf("JWT_SECRET" to "dev-secret-change-me")::get) }
    }

    @Test
    fun emptyMailSettingsDisableMail() {
        val env = mapOf("GMAIL_ADDRESS" to "", "GMAIL_APP_PASSWORD" to "", "MAIL_PUBLIC_URL" to " ")
        assertNull(AppConfig.fromEnv(env::get).mailService(MemoryMailRepository(), SECRET))
    }

    @Test
    fun partialMailSettingsFail() {
        val env = mapOf("GMAIL_ADDRESS" to "sender@example.test")
        val config = AppConfig.fromEnv(env::get)
        assertThrows<IllegalArgumentException> { config.mailService(MemoryMailRepository(), SECRET) }
    }

    @Test
    fun completeMailSettingsConfigureSenderWithoutConnecting() {
        val env = mapOf(
            "GMAIL_ADDRESS" to "sender@example.test",
            "GMAIL_APP_PASSWORD" to "fake app password",
            "MAIL_PUBLIC_URL" to "https://messenger.example.test",
        )
        assertNotNull(AppConfig.fromEnv(env::get).mailService(MemoryMailRepository(), SECRET))
    }

    @Test
    fun smtpDefaultsDoNotEnableMailWithoutCredentials() {
        val env = mapOf("SMTP_HOST" to "smtp-relay.brevo.com", "SMTP_PORT" to "587", "SMTP_LOGIN" to "login@smtp-brevo.com")
        assertNull(AppConfig.fromEnv(env::get).mailService(MemoryMailRepository(), SECRET))
    }

    @Test
    fun brevoUsesSeparateAuthenticationAndSenderSettings() {
        val env = brevoEnvironment()
        assertNotNull(AppConfig.fromEnv(env::get).mailService(MemoryMailRepository(), SECRET))
    }

    @Test
    fun incompleteOrInvalidSmtpSettingsFail() {
        val env = brevoEnvironment()
        val cases = listOf(
            env - "SMTP_FROM",
            env + ("SMTP_FROM" to "login@smtp-brevo.com"),
            env + ("SMTP_PORT" to "99999"),
            env + ("GMAIL_ADDRESS" to "sender@gmail.com"),
        )
        cases.forEach { config ->
            assertThrows<IllegalArgumentException> { AppConfig.fromEnv(config::get).mailService(MemoryMailRepository(), SECRET) }
        }
    }

    private fun brevoEnvironment() = mapOf(
        "SMTP_LOGIN" to "login@smtp-brevo.com",
        "SMTP_KEY" to "example-smtp-key",
        "SMTP_FROM" to "sender@example.test",
        "MAIL_PUBLIC_URL" to "https://messenger.example.test",
    )

    private class MemorySecrets : SecretRepository {
        val values = mutableMapOf<String, String>()
        override fun getOrCreate(name: String, create: () -> String) = values.getOrPut(name, create)
    }

    private companion object {
        val SECRET = "x".repeat(32)
    }
}
