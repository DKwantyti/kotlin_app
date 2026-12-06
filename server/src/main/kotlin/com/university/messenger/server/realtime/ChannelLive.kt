package com.university.messenger.server.realtime

import com.university.messenger.domain.api.LiveEvent
import com.university.messenger.domain.api.MessageResponse
import com.university.messenger.server.AppException
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Open chat sockets for one process. A new, edited, or deleted message is sent
 * to everyone who currently has that channel open.
 */
class ChannelLive(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private data class Connection(val socket: WebSocketSession, val checkMembership: () -> Unit)

    private val sessions = ConcurrentHashMap<UUID, CopyOnWriteArrayList<Connection>>()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun join(channelId: UUID, session: WebSocketSession, checkMembership: () -> Unit) {
        val connection = Connection(session, checkMembership)
        sessions.compute(channelId) { _, room -> (room ?: CopyOnWriteArrayList()).apply { add(connection) } }
        try {
            checkMembership()
            session.send(Frame.Text(json.encodeToString(LiveEvent(type = "ready"))))
            for (frame in session.incoming) {
                if (frame is Frame.Close) break
            }
        } catch (_: AppException) {
            session.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Channel unavailable"))
        } finally {
            sessions.computeIfPresent(channelId) { _, room ->
                room.remove(connection)
                room.takeUnless { it.isEmpty() }
            }
        }
    }

    fun message(channelId: UUID, message: MessageResponse) {
        scope.launch { broadcast(channelId, LiveEvent(type = "message", message = message)) }
    }

    fun deleted(channelId: UUID, messageId: UUID) {
        scope.launch { broadcast(channelId, LiveEvent(type = "deleted", messageId = messageId.toString())) }
    }

    fun channelChanged(channelId: UUID) {
        scope.launch { broadcast(channelId, LiveEvent(type = "channel")) }
    }

    private suspend fun broadcast(channelId: UUID, event: LiveEvent) {
        val room = sessions[channelId] ?: return
        val text = json.encodeToString(event)
        for (connection in room) {
            try {
                connection.checkMembership()
                connection.socket.send(Frame.Text(text))
            } catch (_: AppException) {
                room.remove(connection)
                connection.socket.close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Channel unavailable"))
            } catch (_: Exception) {
                room.remove(connection)
            }
        }
    }
}
