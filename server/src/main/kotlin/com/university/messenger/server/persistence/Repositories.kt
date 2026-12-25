package com.university.messenger.server.persistence

import com.university.messenger.domain.model.Account
import com.university.messenger.domain.model.Attachment
import com.university.messenger.domain.model.ChannelSummary
import com.university.messenger.domain.model.ChannelMember
import com.university.messenger.domain.model.Message
import com.university.messenger.domain.model.Role
import com.university.messenger.domain.model.StudentItem
import java.time.Instant
import java.util.UUID

data class StoredUser(
    val account: Account,
    val passwordHash: String,
    val emailVerified: Boolean = false,
)

data class NewAttachment(
    val id: UUID,
    val originalName: String,
    val storedName: String,
    val contentType: String,
    val sizeBytes: Long,
)

data class StoredAttachment(
    val attachment: Attachment,
    val storedName: String,
    val channelId: UUID,
)

data class TeacherInvite(
    val email: String,
    val department: String,
    val codeHash: String,
    val expiresAt: Instant,
    val attemptsLeft: Int = 5,
)

interface UserRepository {
    fun saveTeacherInvite(invite: TeacherInvite)
    fun redeemTeacherInvite(
        id: UUID,
        email: String,
        hashPassword: () -> String,
        displayName: String,
        verify: (String) -> Boolean,
    ): Account?

    fun insertStudent(id: UUID, email: String, passwordHash: String, displayName: String): Account
    fun insertTeacher(id: UUID, email: String, passwordHash: String, displayName: String, department: String): Account
    fun updateDisplayName(id: UUID, name: String): Account?
    fun findByEmail(email: String): StoredUser?
    fun findById(id: UUID): StoredUser?
    fun listByRole(role: Role, includeDeleted: Boolean): List<Account>
    fun readUserAvatar(id: UUID): ByteArray?
    fun writeUserAvatar(id: UUID, image: ByteArray?)
}

interface ChannelRepository {
    fun createGroup(name: String, description: String?, owner: Account): ChannelSummary
    fun findDirect(first: UUID, second: UUID): ChannelSummary?
    fun createDirect(owner: Account, other: Account): ChannelSummary
    fun listFor(userId: UUID): List<ChannelSummary>
    fun findChannel(id: UUID): ChannelSummary?
    fun isMember(channelId: UUID, userId: UUID): Boolean
    fun addMember(channelId: UUID, userId: UUID)
    fun members(channelId: UUID): List<ChannelMember>
    fun hasVisibleMessagesFrom(channelId: UUID, userId: UUID): Boolean
    fun removeMember(channelId: UUID, userId: UUID)
    fun updateGroup(channelId: UUID, name: String, description: String?)
    fun readGroupAvatar(channelId: UUID): ByteArray?
    fun writeGroupAvatar(channelId: UUID, image: ByteArray?)
}

interface SecretRepository {
    /** Returns the stored value, saving the result of [create] first when none exists. */
    fun getOrCreate(name: String, create: () -> String): String
}

data class MailState(val verified: Boolean, val notifications: Boolean)

data class MailRecipient(val id: UUID, val email: String)

enum class VerificationClaim { CLAIMED, NOT_DUE, LIMIT_REACHED }

sealed interface GroupMailClaim {
    data object NotAllowed : GroupMailClaim
    data object TooManyRecipients : GroupMailClaim
    data class Claimed(val recipients: List<MailRecipient>) : GroupMailClaim
}

/** Each claim checks and records a send atomically, so concurrent requests cannot send twice. */
interface MailRepository {
    fun state(userId: UUID): MailState?
    fun setNotifications(userId: UUID, enabled: Boolean): Boolean
    fun claimVerification(
        userId: UUID,
        tokenHash: String,
        now: Instant,
        allowedIfLastSentBefore: Instant,
        windowStart: Instant,
        windowLimit: Int,
    ): VerificationClaim
    fun confirmVerification(tokenHash: String, now: Instant, sentAfter: Instant): Boolean
    fun claimGroupMail(
        channelId: UUID,
        ownerId: UUID,
        now: Instant,
        allowedIfLastSentBefore: Instant,
        maxRecipients: Int,
    ): GroupMailClaim
    fun claimDirectMailRecipient(channelId: UUID, senderId: UUID, now: Instant, allowedIfLastSentBefore: Instant): MailRecipient?
}

interface MessageRepository {
    fun append(
        channelId: UUID,
        author: Account,
        body: String,
        attachment: NewAttachment?,
        studentItem: Boolean,
        replyToId: UUID? = null,
    ): Message

    fun setReaction(id: UUID, userId: UUID, emoji: String?): Message?

    fun history(channelId: UUID, limit: Int, query: String = ""): List<Message>
    fun findMessage(id: UUID): Message?
    fun edit(id: UUID, body: String): Message
    fun softDelete(id: UUID)
    fun hardDelete(id: UUID): List<String>
    fun attachment(id: UUID): StoredAttachment?
    fun studentItems(studentId: UUID): List<StudentItem>
}
