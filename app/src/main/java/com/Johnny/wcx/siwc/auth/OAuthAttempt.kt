package com.Johnny.wcx.siwc.auth

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

internal const val ISSUER = "https://auth.openai.com"
internal const val RESOURCE = "https://api.openai.com/v1"
internal const val DIRECT = "chatgpt.tokens.use.direct"
internal const val AUTHORIZE = "$ISSUER/api/accounts/authorize"
private const val FIRST_CLIENT = "dynamic_agent_client"
private const val CALLBACK = "/auth/callback"
private const val SCOPES = "openid profile email offline_access resource.invoke $DIRECT"
private val rng = SecureRandom()
internal fun base64url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
private fun randomValue() = base64url(ByteArray(32).also(rng::nextBytes))

/** Retain only the issued client (not the one-use code) for one user-requested retry. */
internal class PendingRegistration(
    private val host: String,
    private val client: String,
    private val started: Long = System.nanoTime(),
) {
    fun clientFor(currentHost: String, now: Long = System.nanoTime()): String? =
        client.takeIf { currentHost == host && now - started in 0 until TimeUnit.MINUTES.toNanos(10) }
}

/** Per-attempt state is only held in memory. Never log the callback or authorization URL. */
internal class OAuthAttempt(
    host: String,
    private val returningClient: String?,
    val port: Int,
    requestConsent: Boolean,
) {
    val redirect = "http://127.0.0.1:$port$CALLBACK"
    private val state = randomValue()
    val nonce = randomValue()
    val verifier = randomValue()
    val url = buildMap {
        put("client_id", returningClient ?: FIRST_CLIENT)
        if (returningClient == null) put("agent_name_hint", "WCX")
        // Deliberately omit ID and email hints from Android browser intents.
        if (requestConsent) put("prompt", "consent")
        put("ext_agent_host_id", host)
        put("response_type", "code")
        put("redirect_uri", redirect)
        put("scope", SCOPES)
        put("resource", RESOURCE)
        put("state", state)
        put("nonce", nonce)
        put("code_challenge_method", "S256")
        put("code_challenge", base64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())))
    }.entries.joinToString("&", "$AUTHORIZE?") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }

    class Grant(val clientId: String, val code: String)

    /** Noise (favicon, bad Host, another app's requests, stale state) never consumes this attempt. */
    fun parse(target: String): Grant? {
        if (!target.startsWith("$CALLBACK?") || '#' in target) return null
        val fields = mutableMapOf<String, String>()
        try {
            for (pair in target.substringAfter('?').split('&')) {
                val name = URLDecoder.decode(pair.substringBefore('='), "UTF-8")
                val value = URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
                if (fields.put(name, value) != null) return null
            }
        } catch (_: IllegalArgumentException) {
            return null
        }
        val returned = fields["state"] ?: return null
        if (!MessageDigest.isEqual(state.toByteArray(), returned.toByteArray())) return null
        if ("iss" in fields && fields["iss"] != ISSUER) throw SiwcAuth.Failure("登录来源校验失败")
        if ("error" in fields) throw SiwcAuth.Failure(
            if (fields["error"] == "access_denied") "未同意授权，登录已取消" else "授权失败，请重新登录"
        )
        val client = fields["client_id"] ?: returningClient
        if (client == null || client == FIRST_CLIENT || !client.matches(Regex("[A-Za-z0-9._-]{1,256}")) ||
            (returningClient != null && client != returningClient)
        ) throw SiwcAuth.Failure("登录注册信息不匹配，请重试")
        val code = fields["code"]?.takeIf { s -> s.isNotEmpty() && s.all { it.code in 33..126 } }
            ?: throw SiwcAuth.Failure("没有收到有效授权码，请重试")
        return Grant(client, code)
    }
}

/** Start listening before launching the external browser; release the socket before any token exchange. */
internal suspend fun receiveGrant(
    host: String,
    returningClient: String?,
    requestConsent: Boolean,
    openBrowser: suspend (String) -> Unit,
): Pair<OAuthAttempt, OAuthAttempt.Grant> {
    val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    val deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(3)
    val ctx = currentCoroutineContext()
    ServerSocket(0, 4, loopback).use { server ->
        server.soTimeout = 400
        val attempt = OAuthAttempt(host, returningClient, server.localPort, requestConsent)
        openBrowser(attempt.url)
        while (System.nanoTime() < deadline) {
            ctx.ensureActive()
            val peer = try { server.accept() } catch (_: SocketTimeoutException) { continue }
            peer.use {
                if (it.inetAddress != loopback) return@use
                it.soTimeout = 500
                val target = try { it.requestTarget(attempt.port) } catch (_: java.io.IOException) { null }
                ctx.ensureActive()
                if (System.nanoTime() >= deadline) throw SiwcAuth.Failure("登录超时，请重新登录")
                val grant = try {
                    target?.let(attempt::parse)
                } catch (failure: SiwcAuth.Failure) {
                    it.reply(false)
                    throw failure
                }
                it.reply(grant != null)
                if (grant != null) return attempt to grant
            }
        }
    }
    throw SiwcAuth.Failure("登录超时，请重新登录")
}

private fun Socket.requestTarget(expectedPort: Int): String? {
    val input: InputStream = getInputStream().buffered()
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
    var remaining = 16_384
    fun line(): String? {
        val out = StringBuilder()
        while (--remaining > 0 && System.nanoTime() < deadline) {
            val b = input.read()
            if (b == 13 && input.read() == 10) return out.toString()
            if (b !in 32..126) return null
            out.append(b.toChar())
        }
        return null
    }
    val request = line()?.split(' ') ?: return null
    if (request.size != 3 || request[0] != "GET" || request[2] != "HTTP/1.1") return null
    var hasHost = false
    while (true) {
        val header = line() ?: return null
        if (header.isEmpty()) break
        if (':' !in header) return null
        when (header.substringBefore(':').trim().lowercase()) {
            "host" -> {
                if (hasHost || header.substringAfter(':').trim() != "127.0.0.1:$expectedPort") return null
                hasHost = true
            }
            "transfer-encoding", "content-length" -> return null
        }
    }
    return request[1].takeIf { hasHost }
}

private fun Socket.reply(accepted: Boolean) {
    val status = if (accepted) "200 OK" else "400 Bad Request"
    val body = (if (accepted) "已收到授权回调，请关闭此页并返回 WCX 查看登录结果。" else "此请求无效或已取消，请返回 WCX。").toByteArray()
    val headers = "HTTP/1.1 $status\r\nContent-Type: text/plain; charset=utf-8\r\n" +
        "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'\r\n" +
        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
    try {
        getOutputStream().apply { write(headers.toByteArray()); write(body); flush() }
    } catch (_: java.io.IOException) {
        // A browser closing its tab cannot undo a state-validated callback.
    }
}
