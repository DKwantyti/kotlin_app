package com.university.messenger.server.persistence

import java.time.Instant
import java.util.UUID

class MemoryMailRepository : MailRepository {
    private class Mailbox(
        val email: String,
        var verified: Boolean = false,
        var notifications: Boolean = false,
        var verifyHash: String? = null,
        var verifySentAt: Instant? = null,
        var lastDirectMailAt: Instant? = null,
    )

    private class Group(val ownerId: UUID, val memberIds: List<UUID>, var lastMailAt: Instant? = null)

    private val boxes = linkedMapOf<UUID, Mailbox>()
    private val groups = mutableMapOf<UUID, Group>()
    private val directs = mutableMapOf<UUID, List<UUID>>()

    fun addUser(email: String, verified: Boolean = false, notifications: Boolean = false): UUID {
        val id = UUID.randomUUID()
        boxes[id] = Mailbox(email, verified, notifications)
        return id
    }

    fun recordVerificationSent(id: UUID, at: Instant) {
        boxes.getValue(id).verifySentAt = at
    }

    fun addGroup(ownerId: UUID, memberIds: List<UUID>): UUID {
        val id = UUID.randomUUID()
        groups[id] = Group(ownerId, listOf(ownerId) + memberIds)
        return id
    }

    fun addDirect(first: UUID, second: UUID): UUID {
        val id = UUID.randomUUID()
        directs[id] = listOf(first, second)
        return id
    }

    override fun state(userId: UUID): MailState? = boxes[userId]?.let { MailState(it.verified, it.notifications) }

    override fun setNotifications(userId: UUID, enabled: Boolean): Boolean {
        val box = boxes[userId] ?: return false
        if (enabled && !box.verified) return false
        box.notifications = enabled
        return true
    }

    override fun claimVerification(
        userId: UUID,
        tokenHash: String,
        now: Instant,
        allowedIfLastSentBefore: Instant,
        windowStart: Instant,
        windowLimit: Int,
    ): VerificationClaim {
        val box = boxes[userId] ?: return VerificationClaim.NOT_DUE
        val due = !box.verified && box.verifySentAt.let { it == null || !it.isAfter(allowedIfLastSentBefore) }
        if (!due) return VerificationClaim.NOT_DUE
        val recent = boxes.values.count { it.verifySentAt?.isAfter(windowStart) == true }
        if (recent >= windowLimit) return VerificationClaim.LIMIT_REACHED
        box.verifyHash = tokenHash
        box.verifySentAt = now
        return VerificationClaim.CLAIMED
    }

    override fun confirmVerification(tokenHash: String, now: Instant, sentAfter: Instant): Boolean {
        val box = boxes.values.firstOrNull {
            !it.verified && it.verifyHash == tokenHash && it.verifySentAt?.isAfter(sentAfter) == true
        } ?: return false
        box.verified = true
        box.verifyHash = null
        return true
    }

    override fun claimGroupMail(
        channelId: UUID,
        ownerId: UUID,
        now: Instant,
        allowedIfLastSentBefore: Instant,
        maxRecipients: Int,
    ): GroupMailClaim {
        val group = groups[channelId]?.takeIf { it.ownerId == ownerId } ?: return GroupMailClaim.NotAllowed
        if (group.lastMailAt?.isAfter(allowedIfLastSentBefore) == true) return GroupMailClaim.NotAllowed
        val recipients = group.memberIds.filter { it != ownerId }
            .mapNotNull { id -> boxes[id]?.takeIf { it.verified && it.notifications }?.let { MailRecipient(id, it.email) } }
        if (recipients.size > maxRecipients) return GroupMailClaim.TooManyRecipients
        group.lastMailAt = now
        return GroupMailClaim.Claimed(recipients)
    }

    override fun claimDirectMailRecipient(
        channelId: UUID,
        senderId: UUID,
        now: Instant,
        allowedIfLastSentBefore: Instant,
    ): MailRecipient? {
        val id = directs[channelId]?.firstOrNull { it != senderId } ?: return null
        val box = boxes[id]?.takeIf { it.verified && it.notifications } ?: return null
        if (box.lastDirectMailAt?.isAfter(allowedIfLastSentBefore) == true) return null
        box.lastDirectMailAt = now
        return MailRecipient(id, box.email)
    }
}
