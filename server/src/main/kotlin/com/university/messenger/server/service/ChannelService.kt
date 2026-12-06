package com.university.messenger.server.service

import com.university.messenger.domain.model.Account
import com.university.messenger.domain.model.ChannelKind
import com.university.messenger.domain.policy.RegistrationRules
import com.university.messenger.domain.model.ChannelSummary
import com.university.messenger.domain.model.ChannelMember
import com.university.messenger.domain.model.Role
import com.university.messenger.server.AppException
import com.university.messenger.server.persistence.ChannelRepository
import com.university.messenger.server.persistence.UserRepository
import java.util.UUID

class ChannelService(
    private val channels: ChannelRepository,
    private val users: UserRepository,
) {
    fun list(actor: Account): List<ChannelSummary> {
        actor.ensureActive()
        return channels.listFor(actor.id)
    }

    fun listTeachers(actor: Account): List<Account> {
        actor.ensureActive()
        return users.listByRole(Role.TEACHER, includeDeleted = false)
    }

    fun createGroup(actor: Account, name: String, description: String?): ChannelSummary {
        actor.ensureActive()
        val (title, about) = groupFields(name, description)
        return channels.createGroup(title, about, actor)
    }

    fun details(actor: Account, channelId: UUID): Pair<ChannelSummary, List<ChannelMember>> {
        val channel = requireMember(actor, channelId)
        val members = channels.members(channelId)
        val peer = members.firstOrNull { it.id != actor.id }
        val summary = if (channel.kind == ChannelKind.DIRECT && peer != null) {
            channel.copy(title = peer.displayName)
        } else channel
        return summary to members
    }

    fun updateGroup(actor: Account, channelId: UUID, name: String, description: String?): ChannelSummary {
        requireOwner(actor, channelId)
        val (title, about) = groupFields(name, description)
        channels.updateGroup(channelId, title, about)
        return requireMember(actor, channelId)
    }

    fun removeMember(actor: Account, channelId: UUID, memberId: UUID) {
        requireOwner(actor, channelId)
        if (actor.id == memberId) throw AppException.BadRequest("The group owner cannot be removed")
        channels.removeMember(channelId, memberId)
    }

    fun leaveGroup(actor: Account, channelId: UUID) {
        val channel = requireMember(actor, channelId)
        if (channel.kind != ChannelKind.GROUP) throw AppException.BadRequest("Only groups can be left")
        if (channel.createdBy == actor.id) throw AppException.BadRequest("The group owner cannot leave")
        channels.removeMember(channelId, actor.id)
    }

    fun groupAvatar(actor: Account, channelId: UUID): ByteArray? {
        requireMember(actor, channelId)
        return channels.readGroupAvatar(channelId)
    }

    fun setGroupAvatar(actor: Account, channelId: UUID, image: ByteArray?) {
        requireOwner(actor, channelId)
        channels.writeGroupAvatar(channelId, image)
    }

    fun memberAvatar(actor: Account, channelId: UUID, memberId: UUID): ByteArray? {
        requireMember(actor, channelId)
        if (!channels.isMember(channelId, memberId) && !channels.hasVisibleMessagesFrom(channelId, memberId)) return null
        return users.readUserAvatar(memberId)
    }

    private fun groupFields(name: String, description: String?): Pair<String, String?> {
        val trimmed = name.trim()
        if (trimmed.length !in 2..120) {
            throw AppException.BadRequest("Channel name must be 2 to 120 characters")
        }
        val about = description?.trim()?.ifEmpty { null }
        if (about != null && about.length > 500) {
            throw AppException.BadRequest("Description can be at most 500 characters")
        }
        return trimmed to about
    }

    fun addMember(actor: Account, channelId: UUID, email: String) {
        requireOwner(actor, channelId)
        if (!RegistrationRules.isValidEmail(email)) throw AppException.BadRequest("Invalid email")
        val member = users.findByEmail(email.trim().lowercase())?.account?.takeUnless { it.isDeleted() }
            ?: throw AppException.NotFound("User not found")
        channels.addMember(channelId, member.id)
    }

    fun requireMember(actor: Account, channelId: UUID): ChannelSummary {
        actor.ensureActive()
        val channel = channels.findChannel(channelId)?.takeUnless { it.isDeleted() }
            ?: throw AppException.NotFound("Channel not found")
        if (!channels.isMember(channelId, actor.id)) throw AppException.Forbidden("Not allowed")
        return channel
    }

    private fun requireOwner(actor: Account, channelId: UUID) {
        val channel = requireMember(actor, channelId)
        if (channel.kind != ChannelKind.GROUP || channel.createdBy != actor.id) {
            throw AppException.Forbidden("Only the group owner can manage the group")
        }
    }

    fun openDirect(actor: Account, otherId: UUID): ChannelSummary {
        actor.ensureActive()
        if (otherId == actor.id) throw AppException.BadRequest("You cannot message yourself")
        val other = users.findById(otherId)?.account ?: throw AppException.NotFound("User not found")
        if (!actor.canOpenDirectWith(other)) {
            throw AppException.Forbidden("A student can only message a teacher directly")
        }
        val existing = channels.findDirect(actor.id, other.id)
        if (existing != null) return existing.copy(title = other.displayName)
        return channels.createDirect(actor, other)
    }
}

internal fun Account.ensureActive() {
    if (isDeleted()) throw AppException.Unauthorized("Account is disabled")
}
