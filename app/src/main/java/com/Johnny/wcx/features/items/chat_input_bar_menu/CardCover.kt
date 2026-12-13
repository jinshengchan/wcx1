package com.Johnny.wcx.features.items.chat_input_bar_menu

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Fetch a bounded public HTTPS image only on explicit send, without WeChat session data. */
internal object CardCover {
    private const val MAX_BYTES = 2 * 1024 * 1024
    private val client by lazy {
        OkHttpClient.Builder()
            // A forwarding proxy can resolve the target itself, bypassing the public-address check.
            // This client is only for optional public thumbnails and carries no host session state.
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(15, TimeUnit.SECONDS)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    val addresses = Dns.SYSTEM.lookup(hostname)
                    if (addresses.isEmpty() || !addresses.all(::publicAddress)) throw UnknownHostException()
                    return addresses
                }
            })
            .build()
    }

    internal fun publicAddress(ip: InetAddress): Boolean {
        if (ip.isAnyLocalAddress || ip.isLoopbackAddress || ip.isLinkLocalAddress ||
            ip.isSiteLocalAddress || ip.isMulticastAddress) return false
        val bytes = ip.address
        val first = bytes[0].toInt() and 255
        val second = bytes[1].toInt() and 255
        return when (bytes.size) {
            4 -> first in 1..223 && !(first == 100 && second in 64..127) &&
                !(first == 198 && second in 18..19)
            16 -> first in 0x20..0x3f // global unicast, excluding unique-local and mapped addresses
            else -> false
        }
    }

    suspend fun load(source: String): ByteArray {
        val url = requireNotNull(source.toHttpUrlOrNull())
        require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty())
        // Reject IP literals too: a client may bypass its DNS resolver for numeric addresses.
        require(':' !in url.host && url.host.any(Char::isLetter) && '.' in url.host && !url.host.endsWith(".local"))
        val request = Request.Builder().url(url).build()
        val bytes = client.newCall(request).execute().use { result ->
            check(result.code == 200 && result.body.contentLength() <= MAX_BYTES)
            val stream = result.body.byteStream()
            val buffer = ByteArray(8192)
            val out = ByteArrayOutputStream()
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = stream.read(buffer)
                if (count < 0) break
                check(out.size() + count <= MAX_BYTES)
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
        currentCoroutineContext().ensureActive()
        // Keep only a thumbnail, not original metadata or an unbounded decoded bitmap.
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        check(options.outMimeType in setOf("image/jpeg", "image/png", "image/webp", "image/gif"))
        val longest = maxOf(options.outWidth, options.outHeight)
        check(longest in 1..8192 && minOf(options.outWidth, options.outHeight) > 0)
        while (longest / options.inSampleSize > 192) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        val bitmap = checkNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
        try {
            val out = ByteArrayOutputStream()
            for (quality in listOf(86, 66, 45)) {
                out.reset()
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out))
                if (out.size() in 1..32768) return out.toByteArray()
            }
            error("封面太大")
        } finally {
            bitmap.recycle()
        }
    }
}
