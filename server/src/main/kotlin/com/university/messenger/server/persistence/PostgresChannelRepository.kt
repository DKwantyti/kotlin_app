package com.university.messenger.server.persistence

import com.university.messenger.domain.model.Account
import com.university.messenger.domain.model.ChannelKind
import com.university.messenger.domain.model.ChannelLastMessage
import com.university.messenger.domain.model.ChannelSummary
import com.university.messenger.domain.model.ChannelMember
import com.university.messenger.domain.model.DirectChannelKey
import java.sql.ResultSet
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

class PostgresChannelRepository : ChannelRepository {
    override fun createGroup(name: String, description: String?, owner: Account): ChannelSummary {
        val id = UUID.randomUUID()
        val now = Instant.now()
        DatabaseFactory.transaction { sql ->
            sql.update(
                """
                INSERT INTO channels (id, name, description, kind, created_by, created_at)
                VALUES (?, ?, ?, 'GROUP', ?, ?)
                """.trimIndent(),
                id,
                name,
                description,
                owner.id,
                now,
            )
            sql.update(
                "INSERT INTO channel_members (channel_id, user_id, joined_at) VALUES (?, ?, ?)",
                id,
                owner.id,
                now,
            )
        }
        return ChannelSummary(id, name, description, ChannelKind.GROUP, owner.id, null)
    }

    override fun findDirect(first: UUID, second: UUID): ChannelSummary? {
        return DatabaseFactory.transaction { sql ->
            sql.one(
                """
                SELECT id, name, description, kind, created_by, deleted_at, avatar_version
                FROM channels
                WHERE direct_key = ? AND deleted_at IS NULL
                """.trimIndent(),
                DirectChannelKey.of(first, second),
            ) { it.toChannel(it.getString("name")) }
        }
    }

    override fun createDirect(owner: Account, other: Account): ChannelSummary {
        val id = UUID.randomUUID()
        val now = Instant.now()
        val key = DirectChannelKey.of(owner.id, other.id)
        try {
            DatabaseFactory.transaction { sql ->
                sql.update(
                    """
                    INSERT INTO channels (id, name, description, kind, direct_key, created_by, created_at)
                    VALUES (?, ?, NULL, 'DIRECT', ?, ?, ?)
                    """.trimIndent(),
                    id,
                    other.displayName,
                    key,
                    owner.id,
                    now,
                )
                sql.update(
                    "INSERT INTO channel_members (channel_id, user_id, joined_at) VALUES (?, ?, ?)",
                    id,
                    owner.id,
                    now,
                )
                sql.update(
                    "INSERT INTO channel_members (channel_id, user_id, joined_at) VALUES (?, ?, ?)",
                    id,
                    other.id,
                    now,
                )
            }
        } catch (error: SQLException) {
            if (error.isUniqueViolation()) {
                return findDirect(owner.id, other.id) ?: throw error
            }
            throw error
        }
        return ChannelSummary(id, other.displayName, null, ChannelKind.DIRECT, owner.id, null)
    }

    override fun listFor(userId: UUID): List<ChannelSummary> {
        return DatabaseFactory.transaction { sql ->
            sql.query(
                """
                SELECT c.id, c.description, c.kind, c.created_by, c.deleted_at, c.avatar_version,
                       CASE WHEN c.kind = 'DIRECT' THEN (
                           SELECT u.display_name
                           FROM channel_members cm
                           JOIN users u ON u.id = cm.user_id
                           WHERE cm.channel_id = c.id AND cm.user_id <> ?
                           LIMIT 1
                       ) ELSE c.name END AS title,
                       author.display_name AS last_author_name, latest.created_at AS last_message_at
                FROM channels c
                JOIN channel_members me ON me.channel_id = c.id AND me.user_id = ?
                LEFT JOIN LATERAL (
                    SELECT m.author_id, m.created_at
                    FROM messages m
                    WHERE m.channel_id = c.id AND m.deleted_at IS NULL
                    ORDER BY m.created_at DESC, m.id DESC
                    LIMIT 1
                ) latest ON TRUE
                LEFT JOIN users author ON author.id = latest.author_id
                WHERE c.deleted_at IS NULL
                ORDER BY c.created_at DESC
                """.trimIndent(),
                userId,
                userId,
            ) { result ->
                val latest = result.instant("last_message_at")?.let { createdAt ->
                    ChannelLastMessage(result.getString("last_author_name"), createdAt)
                }
                result.toChannel(result.getString("title")).copy(lastMessage = latest)
            }
        }
    }

    override fun findChannel(id: UUID): ChannelSummary? {
        return DatabaseFactory.transaction { sql ->
            sql.one(
                """
                SELECT id, name AS title, description, kind, created_by, deleted_at, avatar_version
                FROM channels
                WHERE id = ?
                """.trimIndent(),
                id,
            ) { it.toChannel(it.getString("title")) }
        }
    }

    override fun addMember(channelId: UUID, userId: UUID) {
        DatabaseFactory.transaction { sql ->
            sql.update(
                """
                INSERT INTO channel_members (channel_id, user_id, joined_at) VALUES (?, ?, ?)
                ON CONFLICT (channel_id, user_id) DO NOTHING
                """.trimIndent(),
                channelId, userId, Instant.now(),
            )
        }
    }

    override fun isMember(channelId: UUID, userId: UUID): Boolean {
        return DatabaseFactory.transaction { sql ->
            sql.one(
                "SELECT 1 AS member FROM channel_members WHERE channel_id = ? AND user_id = ?",
                channelId,
                userId,
            ) { true } ?: false
        }
    }

    override fun members(channelId: UUID): List<ChannelMember> = DatabaseFactory.transaction { sql ->
        sql.query(
            """
            SELECT u.id, u.display_name, u.avatar_version
            FROM channel_members cm JOIN users u ON u.id = cm.user_id
            WHERE cm.channel_id = ? AND u.deleted_at IS NULL
            ORDER BY lower(u.display_name), u.id
            """.trimIndent(),
            channelId,
        ) { ChannelMember(it.uuid("id"), it.getString("display_name"), it.getObject("avatar_version", UUID::class.java)) }
    }

    override fun removeMember(channelId: UUID, userId: UUID) {
        DatabaseFactory.transaction { sql ->
            sql.update("DELETE FROM channel_members WHERE channel_id = ? AND user_id = ?", channelId, userId)
        }
    }

    override fun hasVisibleMessagesFrom(channelId: UUID, userId: UUID): Boolean = DatabaseFactory.transaction { sql ->
        sql.one(
            "SELECT 1 FROM messages WHERE channel_id = ? AND author_id = ? AND deleted_at IS NULL LIMIT 1",
            channelId, userId,
        ) { true } ?: false
    }

    override fun updateGroup(channelId: UUID, name: String, description: String?) {
        DatabaseFactory.transaction { sql ->
            sql.update(
                "UPDATE channels SET name = ?, description = ? WHERE id = ? AND kind = 'GROUP' AND deleted_at IS NULL",
                name, description, channelId,
            )
        }
    }

    override fun readGroupAvatar(channelId: UUID): ByteArray? = DatabaseFactory.transaction { sql ->
        sql.one("SELECT avatar FROM channels WHERE id = ? AND deleted_at IS NULL", channelId) { it.getBytes("avatar") }
    }

    override fun writeGroupAvatar(channelId: UUID, image: ByteArray?) {
        DatabaseFactory.transaction { sql ->
            sql.update(
                "UPDATE channels SET avatar = ?, avatar_version = ? WHERE id = ? AND kind = 'GROUP' AND deleted_at IS NULL",
                image, image?.let { UUID.randomUUID() }, channelId,
            )
        }
    }
}

private fun ResultSet.toChannel(title: String): ChannelSummary {
    return ChannelSummary(
        id = uuid("id"),
        title = title,
        description = getString("description"),
        kind = ChannelKind.valueOf(getString("kind")),
        createdBy = uuid("created_by"),
        deletedAt = instant("deleted_at"),
        avatarVersion = getObject("avatar_version", UUID::class.java),
    )
}
