package com.university.messenger.server.route

import com.university.messenger.server.AppException
import io.ktor.http.ContentType
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respondBytes
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO

private const val MAX_AVATAR_BYTES = 512 * 1024
private const val MAX_AVATAR_DIMENSION = 512

internal suspend fun ApplicationCall.receiveAvatar(): ByteArray {
    if (!request.contentType().match(ContentType.Image.JPEG)) throw AppException.BadRequest("Use a JPEG image")
    val bytes = receiveChannel().readBuffer(MAX_AVATAR_BYTES.toLong() + 1).readByteArray()
    if (bytes.size > MAX_AVATAR_BYTES) throw AppException.BadRequest("Avatar is too large")
    return withContext(Dispatchers.IO) {
        try {
            ImageIO.createImageInputStream(bytes.inputStream()).use { input ->
                val reader = ImageIO.getImageReadersByFormatName("JPEG").next()
                try {
                    reader.input = input
                    if (reader.getWidth(0) !in 1..MAX_AVATAR_DIMENSION || reader.getHeight(0) !in 1..MAX_AVATAR_DIMENSION) {
                        throw AppException.BadRequest("Avatar must be at most 512 by 512 pixels")
                    }
                    ByteArrayOutputStream().use { output ->
                        if (!ImageIO.write(reader.read(0), "JPEG", output)) throw AppException.BadRequest("Invalid JPEG image")
                        output.toByteArray()
                    }
                } finally {
                    reader.dispose()
                }
            }
        } catch (_: IOException) {
            throw AppException.BadRequest("Invalid JPEG image")
        } catch (_: IllegalArgumentException) {
            throw AppException.BadRequest("Invalid JPEG image")
        }
    }
}

internal suspend fun ApplicationCall.respondAvatar(image: ByteArray?) {
    respondBytes(image ?: throw AppException.NotFound("Avatar not found"), ContentType.Image.JPEG)
}
