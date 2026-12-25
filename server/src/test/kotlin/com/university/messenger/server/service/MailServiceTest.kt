package com.university.messenger.server.service

import com.university.messenger.domain.model.StudentAccount
import com.university.messenger.domain.model.TeacherAccount
import com.university.messenger.server.AppException
import com.university.messenger.server.persistence.MemoryMailRepository
import jakarta.mail.MessagingException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant

class MailServiceTest {
    private val mails = MemoryMailRepository()
    private val sent = mutableListOf<Pair<String, String>>()
    private val mail = MailService({ to, _, body -> sent += to to body }, mails, "https://messenger.example", "t".repeat(32))

    @Test
    fun verificationIsSentOnceWithinCooldownAndConfirmedOnceThroughTheLink() = runBlocking {
        val student = student("ola@uni.local")
        mail.sendVerification(student)
        mail.sendVerification(student)

        assertEquals(1, sent.size)
        val token = sent.single().second.substringAfter("token=")
        assertTrue(mail.verify(token))
        assertTrue(mail.preferences(student.id).verified)
        assertFalse(mail.verify(token))
    }

    @Test
    fun notificationsRequireAConfirmedEmail() = runBlocking {
        val student = student("ola@uni.local")
        assertThrows<AppException.Forbidden> { mail.updatePreferences(student.id, true) }

        mail.sendVerification(student)
        mail.verify(sent.single().second.substringAfter("token="))
        assertTrue(mail.updatePreferences(student.id, true).notifications)
    }

    @Test
    fun verificationStopsAtTheGlobalLimitWithoutSending() {
        repeat(20) { mails.recordVerificationSent(mails.addUser("busy$it@uni.local"), Instant.now()) }
        val student = student("ola@uni.local")

        assertThrows<AppException.BadRequest> { runBlocking { mail.sendVerification(student) } }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun smtpFailureIsReportedToTheUser() {
        val failing = MailService({ _, _, _ -> throw MessagingException("down") }, mails, "https://messenger.example", "t".repeat(32))
        assertThrows<AppException.BadRequest> { runBlocking { failing.sendVerification(student("ola@uni.local")) } }
    }

    @Test
    fun onlyTheLecturerOwnerSendsGroupMailToSubscribedMembers() = runBlocking {
        val teacher = teacher("anna@uni.local")
        val subscriber = mails.addUser("sub@uni.local", verified = true, notifications = true)
        val silent = mails.addUser("silent@uni.local", verified = true)
        val group = mails.addGroup(teacher.id, listOf(subscriber, silent))

        assertThrows<AppException.Forbidden> { mail.sendGroupMail(student("ola@uni.local"), group, "Exam", "Room 4") }
        assertThrows<AppException.Forbidden> { mail.sendGroupMail(teacher("other@uni.local"), group, "Exam", "Room 4") }
        assertThrows<AppException.BadRequest> { mail.sendGroupMail(teacher, group, " ", "Room 4") }

        val result = mail.sendGroupMail(teacher, group, "Exam", "Room 4")
        assertEquals(1, result.accepted)
        assertEquals("sub@uni.local", sent.single().first)
        assertThrows<AppException.Forbidden> { mail.sendGroupMail(teacher, group, "Exam", "Again") }

        val unsubscribe = sent.single().second.substringAfter("token=")
        assertFalse(mail.unsubscribe(unsubscribe + "x"))
        assertTrue(mail.unsubscribe(unsubscribe))
        assertFalse(mail.preferences(subscriber).notifications)
    }

    @Test
    fun groupMailRejectsMoreThanFiftySubscribers() {
        val teacher = teacher("anna@uni.local")
        val members = List(51) { mails.addUser("s$it@uni.local", verified = true, notifications = true) }
        val group = mails.addGroup(teacher.id, members)

        assertThrows<AppException.BadRequest> { runBlocking { mail.sendGroupMail(teacher, group, "Exam", "Room 4") } }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun directMessageNotificationIsRateLimited() = runBlocking {
        val teacher = teacher("anna@uni.local")
        val recipient = mails.addUser("ola@uni.local", verified = true, notifications = true)
        val direct = mails.addDirect(teacher.id, recipient)

        mail.notifyDirectMessage(direct, teacher.id)
        mail.notifyDirectMessage(direct, teacher.id)
        assertEquals(listOf("ola@uni.local"), sent.map { it.first })
    }

    private fun student(email: String) = StudentAccount(mails.addUser(email), email, "Student")

    private fun teacher(email: String) = TeacherAccount(mails.addUser(email), email, "Teacher", "Mathematics")
}
