package com.university.messenger.server.route

import com.university.messenger.domain.api.ChannelDetailsResponse
import com.university.messenger.domain.api.ChannelResponse
import com.university.messenger.domain.api.CreateGroupRequest
import com.university.messenger.server.MemoryTokens
import com.university.messenger.server.PlainHasher
import com.university.messenger.server.buildContext
import com.university.messenger.server.module
import com.university.messenger.server.persistence.InMemoryMessenger
import com.university.messenger.server.service.MemoryFileStorage
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import io.ktor.websocket.CloseReason
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class GroupDetailsRouteTest {
    @Test
    fun memberCanLeaveAGroupAndLosesAccess() = testApplication {
        val store = InMemoryMessenger()
        val context = buildContext(store, store, store, MemoryFileStorage(), PlainHasher(), MemoryTokens())
        val owner = context.auth.registerStudent("owner@example.test", "TestPass123", "Owner")
        val member = context.auth.registerStudent("member@example.test", "TestPass123", "Member")
        val outsider = context.auth.registerStudent("guest@example.test", "TestPass123", "Guest")
        val group = context.channels.createGroup(owner.account, "Seminar", null)
        context.channels.addMember(owner.account, group.id, member.account.email)
        val direct = store.createDirect(owner.account, member.account)
        application { module(context) }
        val http = createClient {
            install(ContentNegotiation) { json() }
            install(WebSockets)
        }
        val path = "/api/channels/${group.id}"
        val membership = "$path/membership"

        assertEquals(HttpStatusCode.Forbidden, http.delete(membership) { bearerAuth(outsider.token) }.status)
        assertEquals(HttpStatusCode.BadRequest, http.delete(membership) { bearerAuth(owner.token) }.status)
        assertEquals(HttpStatusCode.BadRequest, http.delete("/api/channels/${direct.id}/membership") {
            bearerAuth(member.token)
        }.status)
        http.webSocket("$path/live", request = { bearerAuth(member.token) }) {
            withTimeout(5_000) { incoming.receive() }
            assertEquals(HttpStatusCode.NoContent, http.delete(membership) { bearerAuth(member.token) }.status)
            assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, withTimeout(5_000) { closeReason.await() }?.code)
        }
        assertEquals(HttpStatusCode.Forbidden, http.get("$path/messages") { bearerAuth(member.token) }.status)
        assertEquals(HttpStatusCode.Forbidden, http.get(path) { bearerAuth(member.token) }.status)
        val remaining = http.get("/api/channels") { bearerAuth(member.token) }.body<List<ChannelResponse>>()
        assertEquals(listOf(direct.id.toString()), remaining.map { it.id })
        val details = http.get(path) { bearerAuth(owner.token) }.body<ChannelDetailsResponse>()
        assertEquals(listOf(owner.account.id.toString()), details.members.map { it.id })
    }

    @Test
    fun onlyGroupMembersCanSeeRosterAndOnlyOwnerCanManageGroup() = testApplication {
        val store = InMemoryMessenger()
        val context = buildContext(store, store, store, MemoryFileStorage(), PlainHasher(), MemoryTokens())
        val owner = context.auth.registerStudent("owner@example.test", "TestPass123", "Owner")
        val member = context.auth.registerStudent("member@example.test", "TestPass123", "Member")
        val outsider = context.auth.registerStudent("guest@example.test", "TestPass123", "Guest")
        val group = context.channels.createGroup(owner.account, "Seminar", null)
        context.channels.addMember(owner.account, group.id, member.account.email)
        application { module(context) }
        val http = createClient {
            install(ContentNegotiation) { json() }
            install(WebSockets)
        }
        val path = "/api/channels/${group.id}"
        val avatar = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "jpeg", this)
        }.toByteArray()

        assertEquals(HttpStatusCode.Forbidden, http.get(path) { bearerAuth(outsider.token) }.status)
        assertEquals(HttpStatusCode.NoContent, http.put("/api/auth/me/avatar") {
            bearerAuth(member.token); contentType(ContentType.Image.JPEG); setBody(avatar)
        }.status)
        val roster = http.get(path) { bearerAuth(member.token) }.body<ChannelDetailsResponse>()
        assertEquals(setOf("Owner", "Member"), roster.members.map { it.displayName }.toSet())
        assertEquals(false, roster.channel.canManageMembers)
        val avatarPath = "$path/members/${member.account.id}/avatar"
        assertEquals(HttpStatusCode.OK, http.get(avatarPath) { bearerAuth(owner.token) }.status)
        assertEquals(HttpStatusCode.Forbidden, http.get(avatarPath) { bearerAuth(outsider.token) }.status)

        assertEquals(HttpStatusCode.Forbidden, http.put("$path/avatar") {
            bearerAuth(member.token); contentType(ContentType.Image.JPEG); setBody(avatar)
        }.status)
        assertEquals(HttpStatusCode.BadRequest, http.put("$path/avatar") {
            bearerAuth(owner.token); contentType(ContentType.Image.JPEG); setBody(byteArrayOf(1, 2, 3))
        }.status)
        assertEquals(HttpStatusCode.NoContent, http.put("$path/avatar") {
            bearerAuth(owner.token); contentType(ContentType.Image.JPEG); setBody(avatar)
        }.status)
        assertEquals(HttpStatusCode.OK, http.get("$path/avatar") { bearerAuth(member.token) }.status)
        assertEquals(HttpStatusCode.OK, http.patch(path) {
            bearerAuth(owner.token); contentType(ContentType.Application.Json)
            setBody(CreateGroupRequest("Renamed", "New description"))
        }.status)
        assertEquals(HttpStatusCode.BadRequest, http.delete("$path/members/${owner.account.id}") {
            bearerAuth(owner.token)
        }.status)
        http.webSocket("$path/live", request = { bearerAuth(member.token) }) {
            withTimeout(5_000) { incoming.receive() }
            assertEquals(HttpStatusCode.NoContent, http.delete("$path/members/${member.account.id}") {
                bearerAuth(owner.token)
            }.status)
            assertEquals(CloseReason.Codes.VIOLATED_POLICY.code, withTimeout(5_000) { closeReason.await() }?.code)
        }
        assertEquals(HttpStatusCode.Forbidden, http.get(path) { bearerAuth(member.token) }.status)
        val updated = http.get(path) { bearerAuth(owner.token) }.body<ChannelDetailsResponse>()
        assertEquals("Renamed", updated.channel.title)
        assertEquals(listOf("Owner"), updated.members.map { it.displayName })
    }
}
