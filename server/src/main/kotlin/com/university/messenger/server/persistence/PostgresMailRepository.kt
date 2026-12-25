package com.university.messenger.server.persistence

import java.time.Instant
import java.util.UUID

class PostgresMailRepository : MailRepository {
    override fun state(userId: UUID): MailState? = DatabaseFactory.transaction { sql ->
        sql.one("SELECT email_verified_at IS NOT NULL, email_notifications FROM users WHERE id = ?", userId) {
            MailState(it.getBoolean(1), it.getBoolean(2))
        }
    }

    override fun setNotifications(userId: UUID, enabled: Boolean): Boolean = DatabaseFactory.transaction { sql ->
        sql.update(
            """
            UPDATE users SET email_notifications = ? WHERE id = ? AND deleted_at IS NULL
                AND (NOT ? OR email_verified_at IS NOT NULL)
            """.trimIndent(),
            enabled, userId, enabled,
        ) > 0
    }

    override fun claimVerification(
        userId: UUID,
        tokenHash: String,
        now: Instant,
        allowedIfLastSentBefore: Instant,
        windowStart: Instant,
        windowLimit: Int,
    ): VerificationClaim = DatabaseFactory.transaction { sql ->
        sql.one("SELECT pg_advisory_xact_lock(609481301)") { Unit }
        val due = sql.one(
            """
            SELECT 1 FROM users WHERE id = ? AND deleted_at IS NULL AND email_verified_at IS NULL
                AND (email_verify_sent_at IS NULL OR email_verify_sent_at <= ?)
            """.trimIndent(),
            userId, allowedIfLastSentBefore,
        ) { Unit } != null
        if (!due) return@transaction VerificationClaim.NOT_DUE
        val recent = sql.one("SELECT count(*) FROM users WHERE email_verify_sent_at > ?", windowStart) { it.getInt(1) } ?: 0
        if (recent >= windowLimit) return@transaction VerificationClaim.LIMIT_REACHED
        sql.update("UPDATE users SET email_verify_hash = ?, email_verify_sent_at = ? WHERE id = ?", tokenHash, now, userId)
        VerificationClaim.CLAIMED
    }

    override fun confirmVerification(tokenHash: String, now: Instant, sentAfter: Instant): Boolean =
        DatabaseFactory.transaction { sql ->
            sql.update(
                """
                UPDATE users SET email_verified_at = ?, email_verify_hash = NULL
                WHERE email_verify_hash = ? AND deleted_at IS NULL AND email_verified_at IS NULL
                    AND email_verify_sent_at > ?
                """.trimIndent(),
                now, tokenHash, sentAfter,
            ) > 0
        }

    override fun claimGroupMail(
        channelId: UUID,
        ownerId: UUID,
        now: Instant,
        allowedIfLastSentBefore: Instant,
        maxRecipients: Int,
    ): GroupMailClaim = DatabaseFactory.transaction { sql ->
        val owned = sql.one(
            """
            SELECT 1 FROM channels
            WHERE id = ? AND created_by = ? AND kind = 'GROUP' AND deleted_at IS NULL
                AND (last_group_mail_at IS NULL OR last_group_mail_at <= ?)
            FOR UPDATE
            """.trimIndent(),
            channelId, ownerId, allowedIfLastSentBefore,
        ) { Unit } != null
        if (!owned) return@transaction GroupMailClaim.NotAllowed
        val recipients = sql.query(
            """
            SELECT u.id, u.email FROM users u JOIN channel_members cm ON cm.user_id = u.id
            WHERE cm.channel_id = ? AND u.id <> ? AND u.deleted_at IS NULL
                AND u.email_verified_at IS NOT NULL AND u.email_notifications
            ORDER BY u.id LIMIT ?
            """.trimIndent(),
            channelId, ownerId, maxRecipients + 1,
        ) { MailRecipient(it.uuid("id"), it.getString("email")) }
        if (recipients.size > maxRecipients) return@transaction GroupMailClaim.TooManyRecipients
        sql.update("UPDATE channels SET last_group_mail_at = ? WHERE id = ?", now, channelId)
        GroupMailClaim.Claimed(recipients)
    }

    override fun claimDirectMailRecipient(
        channelId: UUID,
        senderId: UUID,
        now: Instant,
        allowedIfLastSentBefore: Instant,
    ): MailRecipient? = DatabaseFactory.transaction { sql ->
        sql.one(
            """
            UPDATE users u SET last_direct_mail_at = ? FROM channel_members cm, channels c
            WHERE c.id = ? AND c.kind = 'DIRECT' AND c.deleted_at IS NULL AND cm.channel_id = c.id
                AND cm.user_id = u.id AND u.id <> ? AND u.deleted_at IS NULL AND u.email_notifications
                AND u.email_verified_at IS NOT NULL AND (u.last_direct_mail_at IS NULL OR u.last_direct_mail_at <= ?)
            RETURNING u.id, u.email
            """.trimIndent(),
            now, channelId, senderId, allowedIfLastSentBefore,
        ) { MailRecipient(it.uuid("id"), it.getString("email")) }
    }
}
