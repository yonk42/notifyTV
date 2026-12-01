package io.github.notifytv.server

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray

/** Decodes image bytes into a bitmap whose long edge is at most `maxEdge` px. Null if undecodable. */
fun interface ImageDecoder {
    fun decode(bytes: ByteArray, maxEdge: Int): Bitmap?
}

/** Downloads an image; throws on any failure (bad status, too large, timeout...). */
fun interface ImageFetcher {
    suspend fun fetch(url: String, maxBytes: Int): ByteArray
}

class AndroidImageDecoder : ImageDecoder {
    override fun decode(bytes: ByteArray, maxEdge: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val w = bounds.outWidth
        val h = bounds.outHeight
        if (w <= 0 || h <= 0) return null
        val longEdge = maxOf(w, h)
        var sample = 1
        while (longEdge / (sample * 2) >= maxEdge) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val edge = maxOf(bmp.width, bmp.height)
        if (edge <= maxEdge) return bmp
        val scale = maxEdge.toFloat() / edge
        val scaled = Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt().coerceAtLeast(1),
            (bmp.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled !== bmp) bmp.recycle()
        return scaled
    }
}

class KtorImageFetcher : ImageFetcher {
    private val client by lazy {
        HttpClient(CIO) {
            install(HttpTimeout) {
                requestTimeoutMillis = TIMEOUT_MS
                connectTimeoutMillis = TIMEOUT_MS
                socketTimeoutMillis = TIMEOUT_MS
            }
        }
    }

    override suspend fun fetch(url: String, maxBytes: Int): ByteArray =
        client.prepareGet(url).execute { response ->
            if (!response.status.isSuccess()) error("HTTP ${response.status.value}")
            val length = response.contentLength()
            if (length != null && length > maxBytes) error("image too large")
            val bytes = response.bodyAsChannel().readRemaining(maxBytes + 1L).readByteArray()
            if (bytes.size > maxBytes) error("image too large")
            bytes
        }

    fun close() {
        runCatching { client.close() }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
