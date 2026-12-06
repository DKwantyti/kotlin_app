package com.university.messenger.server.config

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AppConfigTest {
    @Test
    fun emptyMailSettingsDisableMail() {
        val env = mapOf("GMAIL_ADDRESS" to "", "GMAIL_APP_PASSWORD" to "", "MAIL_PUBLIC_URL" to " ")
        assertNull(AppConfig.fromEnv(env::get).mailService())
    }

    @Test
    fun partialMailSettingsFail() {
        val env = mapOf("GMAIL_ADDRESS" to "sender@example.test")
        val config = AppConfig.fromEnv(env::get)
        assertThrows<IllegalArgumentException> { config.mailService() }
    }

    @Test
    fun completeMailSettingsConfigureSenderWithoutConnecting() {
        val env = mapOf(
            "GMAIL_ADDRESS" to "sender@example.test",
            "GMAIL_APP_PASSWORD" to "fake app password",
            "MAIL_PUBLIC_URL" to "https://messenger.example.test",
            "JWT_SECRET" to "x".repeat(32),
        )
        assertNotNull(AppConfig.fromEnv(env::get).mailService())
    }

    @Test
    fun smtpDefaultsDoNotEnableMailWithoutCredentials() {
        val env = mapOf("SMTP_HOST" to "smtp-relay.brevo.com", "SMTP_PORT" to "587", "SMTP_LOGIN" to "login@smtp-brevo.com")
        assertNull(AppConfig.fromEnv(env::get).mailService())
    }

    @Test
    fun brevoUsesSeparateAuthenticationAndSenderSettings() {
        val env = brevoEnvironment()
        assertNotNull(AppConfig.fromEnv(env::get).mailService())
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
            assertThrows<IllegalArgumentException> { AppConfig.fromEnv(config::get).mailService() }
        }
    }

    private fun brevoEnvironment() = mapOf(
        "SMTP_LOGIN" to "login@smtp-brevo.com",
        "SMTP_KEY" to "example-smtp-key",
        "SMTP_FROM" to "sender@example.test",
        "MAIL_PUBLIC_URL" to "https://messenger.example.test",
        "JWT_SECRET" to "x".repeat(32),
    )
}
