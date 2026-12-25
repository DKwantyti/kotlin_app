package com.university.messenger.server

import com.university.messenger.domain.model.Account
import com.university.messenger.domain.model.StaffMember
import com.university.messenger.server.persistence.ChannelRepository
import com.university.messenger.server.persistence.MessageRepository
import com.university.messenger.server.persistence.UserRepository
import com.university.messenger.server.security.BcryptPasswordHasher
import com.university.messenger.server.security.JwtTokenIssuer
import com.university.messenger.server.security.PasswordHasher
import com.university.messenger.server.security.TokenIssuer
import com.university.messenger.server.service.AuthService
import com.university.messenger.server.service.ChannelService
import com.university.messenger.server.service.DeletionCoordinator
import com.university.messenger.server.service.HardDeletionStrategy
import com.university.messenger.server.service.MessageService
import com.university.messenger.server.service.SoftDeletionStrategy
import com.university.messenger.server.realtime.ChannelLive
import com.university.messenger.server.config.AppConfig
import com.university.messenger.server.persistence.PostgresChannelRepository
import com.university.messenger.server.persistence.PostgresMailRepository
import com.university.messenger.server.persistence.PostgresMessageRepository
import com.university.messenger.server.persistence.PostgresSecretRepository
import com.university.messenger.server.persistence.PostgresUserRepository
import com.university.messenger.server.persistence.SchemaMigrator
import com.university.messenger.server.persistence.DatabaseFactory
import com.university.messenger.server.storage.LocalFileStorage
import com.university.messenger.domain.api.AttachmentResponse
import com.university.messenger.domain.api.ChannelResponse
import com.university.messenger.domain.api.ChannelLastMessageResponse
import com.university.messenger.domain.api.MessageResponse
import com.university.messenger.domain.api.UserResponse
import com.university.messenger.domain.model.ChannelSummary
import com.university.messenger.domain.model.Message
import java.util.UUID

class AppContext(
    val users: UserRepository,
    val tokens: TokenIssuer,
    val auth: AuthService,
    val channels: ChannelService,
    val messages: MessageService,
    val live: ChannelLive,
    val mail: com.university.messenger.server.service.MailService?,
)

fun buildContext(
    users: UserRepository,
    channels: ChannelRepository,
    messages: MessageRepository,
    files: com.university.messenger.server.storage.FileStorage,
    hasher: PasswordHasher,
    tokens: TokenIssuer,
    demoTeacherEnabled: Boolean = false,
    mail: com.university.messenger.server.service.MailService? = null,
): AppContext {
    val deletion = DeletionCoordinator(
        listOf(
            SoftDeletionStrategy(messages),
            HardDeletionStrategy(messages, files),
        ),
    )
    return AppContext(
        users = users,
        tokens = tokens,
        auth = AuthService(users, hasher, tokens, demoTeacherEnabled),
        channels = ChannelService(channels, users),
        messages = MessageService(messages, channels, files, deletion),
        live = ChannelLive(),
        mail = mail,
    )
}

fun productionContext(config: AppConfig): AppContext {
    DatabaseFactory.init(config.database)
    SchemaMigrator.run()
    val users = PostgresUserRepository()
    val hasher = BcryptPasswordHasher()
    if (config.demoTeacherEnabled) SeedData.run(users, hasher)
    val secret = config.jwtSecret(PostgresSecretRepository())
    return buildContext(
        users = users,
        channels = PostgresChannelRepository(),
        messages = PostgresMessageRepository(),
        files = LocalFileStorage(config.uploadDir),
        hasher = hasher,
        tokens = JwtTokenIssuer(secret),
        demoTeacherEnabled = config.demoTeacherEnabled,
        mail = config.mailService(PostgresMailRepository(), secret),
    )
}

object SeedData {
    val teacherId: UUID = UUID.fromString("00000000-0000-0000-0000-000000000002")

    fun run(users: UserRepository, hasher: PasswordHasher) {
        if (users.findByEmail("teacher@uni.local") == null) {
            users.insertTeacher(
                teacherId,
                "teacher@uni.local",
                hasher.hash("Teacher12345"),
                "Jan Kowalski",
                "Computer science",
            )
        }
    }
}

fun Account.toResponse(): UserResponse {
    return UserResponse(
        id = id.toString(),
        email = email,
        displayName = displayName,
        role = role.name,
        department = (this as? StaffMember)?.department,
        origin = origin(),
    )
}

fun ChannelSummary.toResponse(viewerId: UUID): ChannelResponse {
    return ChannelResponse(
        id = id.toString(),
        title = title,
        kind = kind.name,
        canManageMembers = kind == com.university.messenger.domain.model.ChannelKind.GROUP && createdBy == viewerId,
        description = description,
        avatarVersion = avatarVersion?.toString(),
        lastMessage = lastMessage?.let { ChannelLastMessageResponse(it.authorName, it.createdAt.toString()) },
    )
}

fun Message.toResponse(): MessageResponse {
    return MessageResponse(
        id = id.toString(),
        channelId = channelId.toString(),
        authorId = authorId.toString(),
        authorName = authorName,
        body = body,
        createdAt = createdAt.toString(),
        updatedAt = updatedAt.toString(),
        replyToId = replyToId?.toString(),
        reactions = reactions.mapKeys { it.key.toString() },
        authorAvatarVersion = authorAvatarVersion?.toString(),
        attachments = attachments.filterNot { it.isDeleted() }.map { attachment ->
            AttachmentResponse(
                id = attachment.id.toString(),
                fileName = attachment.originalName,
                contentType = attachment.contentType,
                sizeBytes = attachment.sizeBytes,
            )
        },
    )
}
