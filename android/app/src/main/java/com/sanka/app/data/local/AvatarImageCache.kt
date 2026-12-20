package com.sanka.app.data.local

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.math.min

object AvatarImageCache {
    private val cache = object : LruCache<String, Bitmap>(24 * 1024) { // ~24 MB cap (KB units)
        override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
    }

    @Volatile
    private var diskDir: File? = null

    fun init(context: Context) {
        if (diskDir != null) return
        val dir = File(context.applicationContext.cacheDir, "sanka_avatars")
        dir.mkdirs()
        diskDir = dir
    }

    private fun diskFile(fullUrl: String): File? {
        val dir = diskDir ?: return null
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(fullUrl.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.img")
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun resolveFullUrl(serverUrl: String, avatarUrl: String?): String? {
        val path = avatarUrl?.trim().orEmpty()
        if (path.isEmpty()) return null
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        val base = serverUrl.trim().trimEnd('/')
        if (base.isEmpty()) return null
        return if (path.startsWith("/")) "$base$path" else "$base/$path"
    }

    fun getCached(fullUrl: String?): Bitmap? {
        if (fullUrl.isNullOrBlank()) return null
        cache.get(fullUrl)?.let { return it }
        val file = diskFile(fullUrl)
        if (file != null && file.exists()) {
            val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            if (bmp != null) {
                cache.put(fullUrl, bmp)
                return bmp
            }
        }
        return null
    }

    /** Pre-populates RAM & disk cache immediately after uploading a new profile picture. */
    fun put(fullUrl: String?, bytes: ByteArray) {
        if (fullUrl.isNullOrBlank() || bytes.isEmpty()) return
        val bmp = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
        if (bmp != null) cache.put(fullUrl, bmp)
        diskFile(fullUrl)?.let { file ->
            runCatching { file.writeBytes(bytes) }
        }
    }

    suspend fun load(fullUrl: String?): Bitmap? {
        if (fullUrl.isNullOrBlank()) return null
        getCached(fullUrl)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder().url(fullUrl).build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bytes = resp.body?.bytes() ?: return@use null
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@use null
                    cache.put(fullUrl, bmp)
                    diskFile(fullUrl)?.let { file -> runCatching { file.writeBytes(bytes) } }
                    bmp
                }
            }.getOrNull()
        }
    }

    /**
     * Reads a picked photo URI, center-crops it to a square, scales to [targetSizePx],
     * and compresses to JPEG bytes suitable for avatar & PhotoPin upload.
     */
    suspend fun encodeSquareAvatarJpeg(context: Context, uri: Uri, targetSizePx: Int = 384): ByteArray? {
        return withContext(Dispatchers.IO) {
            runCatching {
                // First pass: decode bounds to avoid OOM on high-megapixel camera photos
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, boundsOpts)
                }
                if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return@runCatching null

                var sample = 1
                val minDim = min(boundsOpts.outWidth, boundsOpts.outHeight)
                while (minDim / (sample * 2) >= targetSizePx) {
                    sample *= 2
                }

                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOpts)
                } ?: return@runCatching null

                val cropSize = min(decoded.width, decoded.height)
                val x = (decoded.width - cropSize) / 2
                val y = (decoded.height - cropSize) / 2
                val square = Bitmap.createBitmap(decoded, x, y, cropSize, cropSize)
                if (square !== decoded) decoded.recycle()

                val scaled = if (square.width != targetSizePx) {
                    Bitmap.createScaledBitmap(square, targetSizePx, targetSizePx, true).also {
                        if (it !== square) square.recycle()
                    }
                } else {
                    square
                }

                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 86, out)
                scaled.recycle()
                out.toByteArray()
            }.getOrNull()
        }
    }
}
