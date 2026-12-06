package com.university.messenger.server.config

import com.university.messenger.server.service.GmailSender
import com.university.messenger.server.service.MailService
import java.nio.file.Path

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
) {
    fun mailService(): MailService? {
        if (gmailAddress == null && gmailAppPassword == null && mailPublicUrl == null) return null
        require(gmailAddress != null && gmailAppPassword != null && mailPublicUrl != null) {
            "Set GMAIL_ADDRESS, GMAIL_APP_PASSWORD and MAIL_PUBLIC_URL together"
        }
        return MailService(
            GmailSender(gmailAddress, gmailAppPassword),
            mailPublicUrl,
            jwtSecret,
        )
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
        )
    }
}
