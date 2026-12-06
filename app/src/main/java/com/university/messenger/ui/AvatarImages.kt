package com.university.messenger.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.widget.ImageView
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import com.university.messenger.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal class AvatarImages(private val scope: CoroutineScope) {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val pending = mutableMapOf<String, Deferred<Bitmap?>>()

    fun clear(view: ImageView, fallback: Int = R.drawable.ic_person) {
        (view.tag as? Job)?.cancel()
        view.tag = null
        view.setImageResource(fallback)
    }

    fun show(view: ImageView, key: String?, fallback: Int = R.drawable.ic_person, fetch: suspend () -> ByteArray?) {
        clear(view, fallback)
        if (key == null) return
        view.tag = scope.launch {
            val bitmap = cache.get(key) ?: load(key, fetch) ?: return@launch
            view.setImageDrawable(RoundedBitmapDrawableFactory.create(view.resources, bitmap).apply { isCircular = true })
        }
    }

    private suspend fun load(key: String, fetch: suspend () -> ByteArray?): Bitmap? {
        val request = pending.getOrPut(key) {
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    val bytes = fetch() ?: return@async null
                    withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                        ?.also { cache.put(key, it) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                } finally {
                    pending.remove(key)
                }
            }
        }
        return request.await()
    }
}

internal suspend fun prepareAvatar(resolver: ContentResolver, uri: Uri): ByteArray = withContext(Dispatchers.IO) {
    val size = 384
    val decoded = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val ratio = minOf(1.0, size.toDouble() / maxOf(info.size.width, info.size.height))
            decoder.setTargetSize((info.size.width * ratio).toInt().coerceAtLeast(1),
                (info.size.height * ratio).toInt().coerceAtLeast(1))
        }
    } else {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > size * 2) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: error("Could not read the avatar image")
    }
    val edge = minOf(decoded.width, decoded.height)
    val cropped = Bitmap.createBitmap(decoded, (decoded.width - edge) / 2, (decoded.height - edge) / 2, edge, edge)
    val avatar = if (edge > size) Bitmap.createScaledBitmap(cropped, size, size, true) else cropped
    ByteArrayOutputStream().use {
        check(avatar.compress(Bitmap.CompressFormat.JPEG, 85, it)) { "Could not prepare the avatar image" }
        it.toByteArray()
    }
}
