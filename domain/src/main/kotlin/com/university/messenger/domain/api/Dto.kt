package com.university.messenger.domain.api

import kotlinx.serialization.Serializable

@Serializable
data class RegisterStudentRequest(
    val email: String,
    val password: String,
    val displayName: String,
)

@Serializable
data class RegisterTeacherRequest(
    val email: String,
    val password: String,
    val displayName: String,
    val code: String,
)

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
)

@Serializable
data class CreateGroupRequest(
    val name: String,
    val description: String? = null,
)

@Serializable
data class PostMessageRequest(
    val body: String,
    val replyToId: String? = null,
)

@Serializable
data class ReactionRequest(val emoji: String?)

val messageReactionEmoji = listOf("👍", "❤️", "🔥", "😂", "😮", "😢")

@Serializable
data class EditMessageRequest(
    val body: String,
)

@Serializable
data class ErrorResponse(
    val error: String,
)

@Serializable
data class MailPreferences(val available: Boolean, val verified: Boolean, val notifications: Boolean)

@Serializable
data class UpdateMailPreferences(val notifications: Boolean)

@Serializable
data class GroupMailRequest(val subject: String, val body: String)

@Serializable
data class GroupMailResult(val accepted: Int, val failed: Int)

@Serializable
data class UpdateProfileRequest(val displayName: String)

@Serializable
data class UserResponse(
    val id: String,
    val email: String,
    val displayName: String,
    val role: String,
    val department: String? = null,
    val origin: String,
)

@Serializable
data class AuthResponse(
    val token: String,
    val user: UserResponse,
)

@Serializable
data class AddChannelMemberRequest(val email: String)

@Serializable
data class ChannelResponse(
    val id: String,
    val title: String,
    val kind: String,
    val description: String? = null,
    val canManageMembers: Boolean = false,
    val avatarVersion: String? = null,
    val lastMessage: ChannelLastMessageResponse? = null,
)

@Serializable
data class ChannelLastMessageResponse(val authorName: String, val createdAt: String)

@Serializable
data class ChannelMemberResponse(
    val id: String,
    val displayName: String,
    val owner: Boolean,
    val avatarVersion: String? = null,
)

@Serializable
data class ChannelDetailsResponse(val channel: ChannelResponse, val members: List<ChannelMemberResponse>)

@Serializable
data class AttachmentResponse(
    val id: String,
    val fileName: String,
    val contentType: String,
    val sizeBytes: Long,
)

@Serializable
data class MessageResponse(
    val id: String,
    val channelId: String,
    val authorId: String,
    val authorName: String,
    val body: String,
    val createdAt: String,
    val updatedAt: String,
    val attachments: List<AttachmentResponse>,
    val replyToId: String? = null,
    val reactions: Map<String, String> = emptyMap(),
    val authorAvatarVersion: String? = null,
)

@Serializable
data class LiveEvent(
    val type: String,
    val message: MessageResponse? = null,
    val messageId: String? = null,
)
