package com.university.messenger.server.persistence

import com.university.messenger.domain.api.EditMessageRequest
import com.university.messenger.domain.api.MessageResponse
import com.university.messenger.domain.api.PostMessageRequest
import com.university.messenger.domain.api.ReactionRequest
import com.university.messenger.domain.api.ChannelDetailsResponse
import com.university.messenger.domain.api.AddChannelMemberRequest
import com.university.messenger.domain.api.ChannelResponse
import com.university.messenger.domain.api.CreateGroupRequest
import com.university.messenger.server.AppContext
import com.university.messenger.server.MemoryTokens
import com.university.messenger.server.PlainHasher
import com.university.messenger.server.buildContext
import com.university.messenger.server.config.DatabaseConfig
import com.university.messenger.server.storage.LocalFileStorage
import com.university.messenger.server.service.MailService
import com.university.messenger.server.AppException
import kotlinx.coroutines.runBlocking
import com.university.messenger.server.module
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitForm
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.UUID
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

@EnabledIfEnvironmentVariable(named = "TEST_DB_URL", matches = "jdbc:postgresql:.*")
class PostgresMessengerTest {
    @TempDir
    lateinit var storageRoot: Path

    @Test
    fun groupProfileSearchAndDeletionUseRealPostgres() {
        val url = checkNotNull(System.getenv("TEST_DB_URL"))
        val user = System.getenv("TEST_DB_USER") ?: "postgres"
        val password = System.getenv("TEST_DB_PASSWORD").orEmpty()
        val schema = "test_" + UUID.randomUUID().toString().replace("-", "")
        DriverManager.getConnection(url, user, password).use { admin ->
            admin.createStatement().use { it.execute("CREATE SCHEMA $schema") }
            try {
                val separator = if ('?' in url) "&" else "?"
                DatabaseFactory.init(DatabaseConfig("$url${separator}currentSchema=$schema", user, password))
                SchemaMigrator.run()
                val secrets = PostgresSecretRepository()
                assertEquals("first", secrets.getOrCreate("jwt") { "first" })
                assertEquals("first", secrets.getOrCreate("jwt") { "second" })
                val users = PostgresUserRepository()
                val messages = PostgresMessageRepository()
                val files = LocalFileStorage(storageRoot)
                val context = buildContext(users, PostgresChannelRepository(), messages, files, PlainHasher(), MemoryTokens())
                val student = context.auth.registerStudent("student@uni.local", "Haslo123", "Student").account
                val code = context.auth.issueTeacherCode("teacher@uni.local", "Mathematics")
                val teacher = context.auth.registerTeacher("teacher@uni.local", "Haslo123", "Teacher", code).account
                val renamed = context.auth.updateProfile(teacher, "Professor")
                assertEquals("Professor", users.findById(renamed.id)?.account?.displayName)
                val group = context.channels.createGroup(renamed, "Calculus", null)
                context.channels.addMember(renamed, group.id, student.email)
                assertEquals(listOf(group.id), context.channels.list(student).map { it.id })

                verifyMessageCrud(
                    context, group.id, student.id,
                    context.auth.login(student.email, "Haslo123").token,
                    context.auth.login(teacher.email, "Haslo123").token,
                )

                val sent = mutableListOf<Pair<String, String>>()
                val mail = MailService(
                    { to, _, body -> sent += to to body }, PostgresMailRepository(), "https://messenger.example", "t".repeat(32),
                )
                assertFalse(mail.preferences(student.id).verified)
                assertThrows<AppException.Forbidden> { mail.updatePreferences(student.id, true) }
                runBlocking {
                    mail.sendVerification(student)
                    mail.sendVerification(student)
                }
                assertEquals(1, sent.size)
                val verification = sent.single().second.substringAfter("token=")
                val mailContext = buildContext(
                    users, PostgresChannelRepository(), messages, files, PlainHasher(), MemoryTokens(), mail = mail,
                )
                val accessToken = mailContext.auth.login(student.email, "Haslo123").token
                testApplication {
                    application { module(mailContext) }
                    assertEquals(HttpStatusCode.Forbidden, client.get("/api/channels") {
                        header(HttpHeaders.Authorization, "Bearer $accessToken")
                    }.status)
                    assertEquals(HttpStatusCode.OK, client.get("/mail/verify?token=$verification").status)
                    assertFalse(mail.preferences(student.id).verified)
                    val form = parameters { append("token", verification) }
                    assertEquals(HttpStatusCode.OK, client.submitForm("/mail/verify", form).status)
                    assertEquals(HttpStatusCode.BadRequest, client.submitForm("/mail/verify", form).status)
                    assertEquals(HttpStatusCode.OK, client.get("/api/channels") {
                        header(HttpHeaders.Authorization, "Bearer $accessToken")
                    }.status)
                }
                assertTrue(mail.updatePreferences(student.id, true).notifications)
                val direct = context.channels.openDirect(teacher, student.id)
                runBlocking {
                    mail.notifyDirectMessage(direct.id, teacher.id)
                    mail.notifyDirectMessage(direct.id, teacher.id)
                }
                assertEquals(2, sent.size)
                val unsubscribe = sent.last().second.substringAfter("token=")
                val result = runBlocking { mail.sendGroupMail(teacher, group.id, "Calculus", "New assignment") }
                assertEquals(1, result.accepted)
                assertEquals(student.email, sent.last().first)
                assertTrue(mail.unsubscribe(unsubscribe))
                assertFalse(mail.preferences(student.id).notifications)
                assertFalse(mail.unsubscribe(unsubscribe + "x"))

                verifyGroupManagement(
                    context, group.id, student.id,
                    context.auth.login(student.email, "Haslo123").token,
                    context.auth.login(teacher.email, "Haslo123").token,
                )
            } finally {
                admin.createStatement().use { it.execute("DROP SCHEMA $schema CASCADE") }
            }
        }
    }

    private fun verifyGroupManagement(
        context: AppContext,
        groupId: UUID,
        memberId: UUID,
        memberToken: String,
        ownerToken: String,
    ) = testApplication {
        application { module(context) }
        val http = createClient { install(ContentNegotiation) { json() } }
        val path = "/api/channels/$groupId"
        val image = ByteArrayOutputStream().apply {
            ImageIO.write(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), "jpeg", this)
        }.toByteArray()
        assertEquals(HttpStatusCode.NoContent, http.put("/api/auth/me/avatar") {
            bearerAuth(memberToken)
            contentType(ContentType.Image.JPEG)
            setBody(image)
        }.status)
        assertEquals(HttpStatusCode.NoContent, http.put("$path/avatar") {
            bearerAuth(ownerToken)
            contentType(ContentType.Image.JPEG)
            setBody(image)
        }.status)
        val details = http.get(path) { bearerAuth(memberToken) }.body<ChannelDetailsResponse>()
        assertEquals(2, details.members.size)
        assertTrue(details.channel.avatarVersion != null)
        assertTrue(details.members.single { it.id == memberId.toString() }.avatarVersion != null)
        assertEquals(HttpStatusCode.OK, http.get("$path/avatar") { bearerAuth(memberToken) }.status)
        assertEquals(HttpStatusCode.OK, http.patch(path) {
            bearerAuth(ownerToken)
            contentType(ContentType.Application.Json)
            setBody(CreateGroupRequest("Renamed Seminar", "Updated description"))
        }.status)
        assertEquals(HttpStatusCode.Created, http.post("$path/messages") {
            bearerAuth(memberToken)
            contentType(ContentType.Application.Json)
            setBody(PostMessageRequest("Last message"))
        }.status)
        assertEquals(HttpStatusCode.NoContent, http.delete("$path/members/$memberId") { bearerAuth(ownerToken) }.status)
        assertEquals(HttpStatusCode.Forbidden, http.get(path) { bearerAuth(memberToken) }.status)
        val changed = http.get(path) { bearerAuth(ownerToken) }.body<ChannelDetailsResponse>()
        assertEquals("Renamed Seminar", changed.channel.title)
        assertEquals(1, changed.members.size)
        val messages = http.get("$path/messages") { bearerAuth(ownerToken) }.body<List<MessageResponse>>()
        assertTrue(messages.single { it.authorId == memberId.toString() }.authorAvatarVersion != null)
        assertEquals(HttpStatusCode.OK, http.get("$path/members/$memberId/avatar") { bearerAuth(ownerToken) }.status)
        assertEquals(HttpStatusCode.NoContent, http.delete("$path/avatar") { bearerAuth(ownerToken) }.status)
        assertEquals(HttpStatusCode.NotFound, http.get("$path/avatar") { bearerAuth(ownerToken) }.status)
        val member = context.users.findById(memberId)!!.account
        assertEquals(HttpStatusCode.NoContent, http.post("$path/members") {
            bearerAuth(ownerToken)
            contentType(ContentType.Application.Json)
            setBody(AddChannelMemberRequest(member.email))
        }.status)
        assertEquals(HttpStatusCode.NoContent, http.delete("$path/membership") { bearerAuth(memberToken) }.status)
        val remaining = http.get("/api/channels") { bearerAuth(memberToken) }.body<List<ChannelResponse>>()
        assertTrue(remaining.none { it.id == groupId.toString() })
        val afterLeave = http.get(path) { bearerAuth(ownerToken) }.body<ChannelDetailsResponse>()
        assertTrue(afterLeave.members.single().owner)
    }

    private fun verifyMessageCrud(
        context: AppContext,
        groupId: UUID,
        studentId: UUID,
        studentToken: String,
        teacherToken: String,
    ) = testApplication {
        application { module(context) }
        val client = createClient { install(ContentNegotiation) { json() } }
        val channelPath = "/api/channels/$groupId"
        suspend fun channel() = client.get("/api/channels") { bearerAuth(teacherToken) }
            .body<List<ChannelResponse>>().single { it.id == groupId.toString() }

        assertNull(channel().lastMessage)
        val bytes = "Calculus notes".toByteArray()
        val upload = client.post("$channelPath/files") {
            bearerAuth(studentToken)
            setBody(MultiPartFormDataContent(formData {
                append("file", bytes, Headers.build {
                    append(HttpHeaders.ContentDisposition, "filename=\"Integral.txt\"")
                })
                append("body", "Draft")
            }))
        }
        assertEquals(HttpStatusCode.Created, upload.status, upload.body<String>())
        val message = upload.body<MessageResponse>()
        assertEquals(message.authorName, channel().lastMessage?.authorName)
        assertEquals(message.createdAt, channel().lastMessage?.createdAt)
        val messageId = UUID.fromString(message.id)
        val messagePath = "/api/messages/$messageId"
        val attachmentId = UUID.fromString(message.attachments.single().id)
        val attachmentPath = "/api/attachments/$attachmentId"
        val item = PostgresMessageRepository().studentItems(studentId).single()
        assertEquals(attachmentId, item.attachmentId)
        val blob = Files.list(storageRoot).use { it.findFirst().orElseThrow() }

        val download = client.get(attachmentPath) { bearerAuth(teacherToken) }
        assertEquals(HttpStatusCode.OK, download.status)
        assertArrayEquals(bytes, download.body<ByteArray>())
        val edit = client.patch(messagePath) {
            bearerAuth(studentToken)
            contentType(ContentType.Application.Json)
            setBody(EditMessageRequest("Solution"))
        }
        assertEquals(HttpStatusCode.OK, edit.status)
        assertEquals("Solution", edit.body<MessageResponse>().body)
        val history = client.get("$channelPath/messages?q=INTEGRAL") { bearerAuth(teacherToken) }
        assertEquals(HttpStatusCode.OK, history.status)
        assertEquals("Solution", history.body<List<MessageResponse>>().single().body)

        val reaction = client.patch("$messagePath/reaction") {
            bearerAuth(teacherToken)
            contentType(ContentType.Application.Json)
            setBody(ReactionRequest("👍"))
        }
        assertEquals(HttpStatusCode.OK, reaction.status)
        val replyResponse = client.post("$channelPath/messages") {
            bearerAuth(teacherToken)
            contentType(ContentType.Application.Json)
            setBody(PostMessageRequest("Reply", message.id))
        }
        assertEquals(HttpStatusCode.Created, replyResponse.status)
        val reply = replyResponse.body<MessageResponse>()
        assertEquals(message.id, reply.replyToId)
        val latest = client.post("$channelPath/messages") {
            bearerAuth(studentToken)
            contentType(ContentType.Application.Json)
            setBody(PostMessageRequest("To be deleted"))
        }.body<MessageResponse>()
        assertEquals(latest.authorName, channel().lastMessage?.authorName)
        assertEquals(latest.createdAt, channel().lastMessage?.createdAt)
        assertEquals(HttpStatusCode.NoContent, client.delete("/api/messages/${latest.id}?mode=soft") {
            bearerAuth(studentToken)
        }.status)
        assertEquals(reply.authorName, channel().lastMessage?.authorName)
        assertEquals(reply.createdAt, channel().lastMessage?.createdAt)
        val unauthorizedDelete = client.delete("$messagePath?mode=hard") { bearerAuth(teacherToken) }
        assertEquals(HttpStatusCode.Forbidden, unauthorizedDelete.status)

        val softDelete = client.delete("$messagePath?mode=soft") { bearerAuth(studentToken) }
        assertEquals(HttpStatusCode.NoContent, softDelete.status)
        assertEquals(reply.id, client.get("$channelPath/messages") {
            bearerAuth(teacherToken)
        }.body<List<MessageResponse>>().single().id)
        assertEquals(HttpStatusCode.NotFound, client.get(attachmentPath) { bearerAuth(teacherToken) }.status)
        assertEquals(emptyList<Any>(), PostgresMessageRepository().studentItems(studentId))
        assertEquals(Triple(true, true, true), deletionMarkers(messageId, attachmentId, item.id))
        assertTrue(Files.exists(blob))

        val hardDelete = client.delete("$messagePath?mode=hard") { bearerAuth(studentToken) }
        assertEquals(HttpStatusCode.NoContent, hardDelete.status)
        assertEquals(Triple(null, null, null), deletionMarkers(messageId, attachmentId, item.id))
        assertFalse(Files.exists(blob))
        val savedReply = client.get("$channelPath/messages") {
            bearerAuth(teacherToken)
        }.body<List<MessageResponse>>().single()
        assertEquals(reply.id, savedReply.id)
        assertNull(savedReply.replyToId, "Hard delete must clear links to the deleted message")
        val replyId = UUID.fromString(reply.id)
        DatabaseFactory.transaction { sql ->
            assertEquals(0, sql.one("SELECT count(*) FROM message_reactions WHERE message_id = ?", messageId) {
                it.getInt(1)
            })
            sql.update("ALTER TABLE messages DROP CONSTRAINT messages_reply_to_fkey")
            sql.update("UPDATE messages SET reply_to_id = ? WHERE id = ?", messageId, replyId)
        }
        SchemaMigrator.run()
        SchemaMigrator.run()
        assertNull(PostgresMessageRepository().findMessage(replyId)?.replyToId, "Migration must repair old links")
    }

    private fun deletionMarkers(messageId: UUID, attachmentId: UUID, itemId: UUID): Triple<Boolean?, Boolean?, Boolean?> =
        DatabaseFactory.transaction { sql ->
            Triple(
                sql.one("SELECT deleted_at IS NOT NULL FROM messages WHERE id = ?", messageId) { it.getBoolean(1) },
                sql.one("SELECT deleted_at IS NOT NULL FROM attachments WHERE id = ?", attachmentId) { it.getBoolean(1) },
                sql.one("SELECT deleted_at IS NOT NULL FROM student_items WHERE id = ?", itemId) { it.getBoolean(1) },
            )
        }
}
