package com.university.messenger.server.service

import com.university.messenger.domain.api.GroupMailResult
import com.university.messenger.domain.api.MailPreferences
import com.university.messenger.domain.model.Account
import com.university.messenger.domain.model.Role
import com.university.messenger.server.AppException
import com.university.messenger.server.persistence.GroupMailClaim
import com.university.messenger.server.persistence.MailRepository
import com.university.messenger.server.persistence.VerificationClaim
import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import java.util.Properties
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

fun interface MailSender {
    fun send(to: String, subject: String, body: String)
}

class SmtpSender(
    host: String,
    port: Int,
    private val login: String,
    private val key: String,
    private val fromAddress: String,
) : MailSender {
    private val session = Session.getInstance(Properties().apply {
        setProperty("mail.smtp.host", host)
        setProperty("mail.smtp.port", port.toString())
        setProperty("mail.smtp.auth", "true")
        setProperty("mail.smtp.starttls.enable", "true")
        setProperty("mail.smtp.starttls.required", "true")
        setProperty("mail.smtp.ssl.checkserveridentity", "true")
        setProperty("mail.smtp.connectiontimeout", "10000")
        setProperty("mail.smtp.timeout", "10000")
        setProperty("mail.smtp.writetimeout", "10000")
    })

    override fun send(to: String, subject: String, body: String) {
        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(fromAddress, true))
            setRecipient(Message.RecipientType.TO, InternetAddress(to, true))
            setSubject(subject, "UTF-8")
            setText(body, "UTF-8")
        }
        Transport.send(message, login, key)
    }
}

class MailService(
    private val sender: MailSender,
    private val mails: MailRepository,
    private val publicUrl: String,
    private val secret: String,
) {
    private val deliveries = Semaphore(4)

    init {
        val uri = URI(publicUrl)
        require(uri.scheme == "https" && uri.host != null && uri.rawQuery == null &&
            uri.rawFragment == null && uri.rawUserInfo == null) { "MAIL_PUBLIC_URL must be a public HTTPS URL" }
        require(secret.length >= 32) { "Set a JWT_SECRET with at least 32 characters when using email" }
    }

    fun preferences(id: UUID): MailPreferences {
        val state = mails.state(id) ?: throw AppException.NotFound("User not found")
        return MailPreferences(true, state.verified, state.notifications)
    }

    fun updatePreferences(id: UUID, enabled: Boolean): MailPreferences {
        if (!mails.setNotifications(id, enabled)) throw AppException.Forbidden("Confirm your email first")
        return preferences(id)
    }

    suspend fun sendVerification(actor: Account) {
        val token = encode(ByteArray(32).also(random::nextBytes))
        val now = Instant.now()
        val claim = mails.claimVerification(
            userId = actor.id,
            tokenHash = digest(token),
            now = now,
            allowedIfLastSentBefore = now.minusSeconds(VERIFY_COOLDOWN_SECONDS),
            windowStart = now.minusSeconds(VERIFY_WINDOW_SECONDS),
            windowLimit = VERIFY_WINDOW_LIMIT,
        )
        when (claim) {
            VerificationClaim.NOT_DUE -> return
            VerificationClaim.LIMIT_REACHED -> throw AppException.BadRequest("Email limit reached. Try again later.")
            VerificationClaim.CLAIMED -> Unit
        }
        if (!deliver(actor.email, "UniMessenger — potwierdź adres e-mail",
                "Otwórz ten link i potwierdź adres w ciągu 24 godzin:\n${link("verify", token)}")) {
            // Keep the cooldown even if SMTP failed so retries remain rate limited.
            throw AppException.BadRequest("Email could not be sent. Try again in two minutes.")
        }
    }

    fun verify(token: String): Boolean {
        val now = Instant.now()
        return mails.confirmVerification(digest(token), now, now.minusSeconds(LINK_LIFETIME_SECONDS))
    }

    fun unsubscribe(token: String): Boolean {
        val rawId = token.substringBefore('.')
        val id = runCatching { UUID.fromString(rawId) }.getOrNull() ?: return false
        if (!MessageDigest.isEqual(unsubscribeToken(id).toByteArray(), token.toByteArray())) return false
        return mails.setNotifications(id, false)
    }

    suspend fun sendGroupMail(actor: Account, channelId: UUID, subject: String, body: String): GroupMailResult {
        if (actor.role != Role.TEACHER) throw AppException.Forbidden("Only lecturers can send group email")
        val title = subject.trim()
        val text = body.trim()
        if (title.length !in 1..120 || title.any { it.isISOControl() } || text.length !in 1..4000) {
            throw AppException.BadRequest("Enter a subject (up to 120 characters) and a message (up to 4000 characters)")
        }
        val now = Instant.now()
        val claim = mails.claimGroupMail(
            channelId, actor.id, now, now.minusSeconds(MAIL_COOLDOWN_SECONDS), GROUP_MAIL_LIMIT,
        )
        val recipients = when (claim) {
            GroupMailClaim.NotAllowed ->
                throw AppException.Forbidden("Only the group owner can send email, once every ten minutes")
            GroupMailClaim.TooManyRecipients ->
                throw AppException.BadRequest("Group email supports up to $GROUP_MAIL_LIMIT subscribed recipients")
            is GroupMailClaim.Claimed -> claim.recipients
        }
        val accepted = coroutineScope {
            recipients.map { recipient ->
                async {
                    deliveries.withPermit {
                        mails.state(recipient.id)?.notifications == true &&
                            deliver(recipient.email, "UniMessenger — $title", "$text\n\n${footer(recipient.id)}")
                    }
                }
            }.awaitAll().count { it }
        }
        return GroupMailResult(accepted, recipients.size - accepted)
    }

    suspend fun notifyDirectMessage(channelId: UUID, senderId: UUID) {
        val now = Instant.now()
        val recipient = mails.claimDirectMailRecipient(channelId, senderId, now, now.minusSeconds(MAIL_COOLDOWN_SECONDS))
            ?: return
        deliver(
            recipient.email,
            "UniMessenger — nowa wiadomość",
            "Otwórz UniMessenger, aby odczytać wiadomość.\n\n${footer(recipient.id)}",
        )
    }

    private suspend fun deliver(to: String, subject: String, body: String): Boolean = withContext(Dispatchers.IO) {
        try {
            sender.send(to, subject, body)
            true
        } catch (_: jakarta.mail.MessagingException) {
            false
        }
    }

    private fun footer(id: UUID): String = "Wyłącz powiadomienia e-mail: ${link("unsubscribe", unsubscribeToken(id))}"

    private fun link(action: String, token: String): String =
        "${publicUrl.trimEnd('/')}/mail/$action?token=$token"

    private fun unsubscribeToken(id: UUID): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
        return "$id.${encode(mac.doFinal("mail-unsubscribe:$id".toByteArray()))}"
    }

    private fun digest(token: String): String =
        encode(MessageDigest.getInstance("SHA-256").digest(token.toByteArray()))

    private fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private companion object {
        val random = SecureRandom()
        const val VERIFY_COOLDOWN_SECONDS = 120L
        const val VERIFY_WINDOW_SECONDS = 600L
        const val VERIFY_WINDOW_LIMIT = 20
        const val LINK_LIFETIME_SECONDS = 86_400L
        const val MAIL_COOLDOWN_SECONDS = 600L
        const val GROUP_MAIL_LIMIT = 50
    }
}
