package com.university.messenger.server.config

import com.university.messenger.domain.policy.RegistrationRules
import com.university.messenger.server.service.MailService
import com.university.messenger.server.service.SmtpSender
import java.nio.file.Path

private const val BREVO_SMTP_HOST = "smtp-relay.brevo.com"
private const val STARTTLS_PORT = 587

data class DatabaseConfig(
    val jdbcUrl: String,
    val user: String,
    val password: String,
)

class AppConfig(
    val port: Int,
    val database: DatabaseConfig,
    val jwtSecret: String,
    val uploadDir: Path,
    val demoTeacherEnabled: Boolean = false,
    private val gmailAddress: String? = null,
    private val gmailAppPassword: String? = null,
    private val mailPublicUrl: String? = null,
    private val smtpHost: String = BREVO_SMTP_HOST,
    private val smtpPort: String = STARTTLS_PORT.toString(),
    private val smtpLogin: String? = null,
    private val smtpKey: String? = null,
    private val smtpFrom: String? = null,
) {
    fun mailService(): MailService? {
        val smtpConfigured = smtpKey != null || smtpFrom != null
        val gmailConfigured = gmailAddress != null || gmailAppPassword != null
        if (!smtpConfigured && !gmailConfigured && mailPublicUrl == null) return null
        require(!(smtpConfigured && gmailConfigured)) { "Configure either SMTP or Gmail credentials" }
        val sender = if (smtpConfigured) {
            require(smtpLogin != null && smtpKey != null && smtpFrom != null) {
                "Set SMTP_LOGIN, SMTP_KEY and SMTP_FROM together"
            }
            require(RegistrationRules.isValidEmail(smtpFrom) && !smtpFrom.endsWith("@smtp-brevo.com", ignoreCase = true)) {
                "SMTP_FROM must be a verified sender email address"
            }
            val port = smtpPort.toIntOrNull()
            require(port != null && port in 1..65535) { "SMTP_PORT must be between 1 and 65535" }
            SmtpSender(smtpHost, port, smtpLogin, smtpKey, smtpFrom)
        } else {
            require(gmailAddress != null && gmailAppPassword != null) {
                "Set GMAIL_ADDRESS and GMAIL_APP_PASSWORD, or configure SMTP credentials"
            }
            SmtpSender("smtp.gmail.com", STARTTLS_PORT, gmailAddress, gmailAppPassword, gmailAddress)
        }
        require(mailPublicUrl != null) { "Set MAIL_PUBLIC_URL when using email" }
        return MailService(sender, mailPublicUrl, jwtSecret)
    }

    companion object {
        fun fromEnv(env: (String) -> String? = System::getenv): AppConfig = AppConfig(
            port = env("PORT")?.toIntOrNull() ?: 8080,
            database = DatabaseConfig(
                jdbcUrl = env("DB_URL") ?: "jdbc:postgresql://localhost:5432/unimessenger",
                user = env("DB_USER") ?: "postgres",
                password = env("DB_PASSWORD") ?: "postgres",
            ),
            jwtSecret = env("JWT_SECRET") ?: "dev-secret-change-me",
            demoTeacherEnabled = env("ENABLE_DEMO_TEACHER") == "true",
            uploadDir = Path.of(env("UPLOAD_DIR") ?: "uploads"),
            gmailAddress = env("GMAIL_ADDRESS")?.trim()?.takeIf(String::isNotEmpty),
            gmailAppPassword = env("GMAIL_APP_PASSWORD")?.filterNot(Char::isWhitespace)?.takeIf(String::isNotEmpty),
            mailPublicUrl = env("MAIL_PUBLIC_URL")?.trim()?.takeIf(String::isNotEmpty),
            smtpHost = env("SMTP_HOST")?.trim()?.takeIf(String::isNotEmpty) ?: BREVO_SMTP_HOST,
            smtpPort = env("SMTP_PORT")?.trim()?.takeIf(String::isNotEmpty) ?: STARTTLS_PORT.toString(),
            smtpLogin = env("SMTP_LOGIN")?.trim()?.takeIf(String::isNotEmpty),
            smtpKey = env("SMTP_KEY")?.trim()?.takeIf(String::isNotEmpty),
            smtpFrom = env("SMTP_FROM")?.trim()?.takeIf(String::isNotEmpty),
        )
    }
}
