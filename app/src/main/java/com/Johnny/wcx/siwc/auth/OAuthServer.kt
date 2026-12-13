package com.Johnny.wcx.siwc.auth

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val DISCOVERY = "$ISSUER/.well-known/openid-configuration"
private const val JWKS = "$ISSUER/.well-known/jwks.json"
private const val TOKEN = "$ISSUER/api/accounts/oauth/token"
private const val REVOKE = "$ISSUER/api/accounts/oauth/revoke"

internal class ExpiredGrant : Exception()
internal class ExpiredCode : Exception()

/** Independent HTTPS client: no app interceptors, logs, cookies, redirects, or retrying one-shot grants. */
internal object OAuthServer {
    private val http by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build()
    }

    private class Result(val status: Int, val content: String) {
        fun json() = Json.parseToJsonElement(content).jsonObject
    }

    private fun request(url: String, fields: Map<String, String>? = null): Result {
        val builder = Request.Builder().url(url).header("Cache-Control", "no-store")
        if (fields != null) {
            val form = FormBody.Builder().apply { fields.forEach { (k, v) -> add(k, v) } }.build()
            builder.post(object : RequestBody() {
                override fun contentType() = form.contentType()
                override fun contentLength() = form.contentLength()
                override fun writeTo(sink: BufferedSink) = form.writeTo(sink)
                override fun isOneShot() = true
            })
        }
        http.newCall(builder.build()).execute().use { response ->
            val bytes = ByteArrayOutputStream()
            val stream = response.body.byteStream()
            val buf = ByteArray(4096)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                require(bytes.size() + n <= 128 * 1024)
                bytes.write(buf, 0, n)
            }
            return Result(response.code, bytes.toString("UTF-8"))
        }
    }

    suspend fun exchange(
        attempt: OAuthAttempt, grant: OAuthAttempt.Grant, selected: Registration?,
    ): Registration = issue(
        grant.clientId, attempt.nonce, selected, false,
        mapOf(
            "grant_type" to "authorization_code",
            "code" to grant.code,
            "code_verifier" to attempt.verifier,
            "redirect_uri" to attempt.redirect,
        )
    )

    suspend fun refresh(selected: Registration): Registration {
        val tokens = checkNotNull(selected.tokens)
        return issue(
            selected.client, tokens.nonce, selected, true,
            mapOf("grant_type" to "refresh_token", "refresh_token" to checkNotNull(tokens.refresh))
        )
    }

    private suspend fun issue(
        client: String, nonce: String, selected: Registration?, rotating: Boolean, fields: Map<String, String>,
    ): Registration {
        // Fetch keys before consuming a one-use code or rotating an existing token.
        val keys = request(JWKS)
        if (keys.status != 200) throw SiwcAuth.Failure("暂时无法获取 OpenAI 签名信息")
        val jwks = keys.json()
        currentCoroutineContext().ensureActive()
        val result = request(TOKEN, fields + mapOf("client_id" to client, "resource" to RESOURCE))
        if (result.status != 200) {
            val code = if (result.status == 400 || result.status == 401) {
                val json = runCatching { result.json() }.getOrNull()
                json?.text("error") ?: (json?.get("error") as? JsonObject)?.text("code")
            } else null
            if (!rotating && code == "invalid_grant") throw ExpiredCode()
            if (rotating && code in setOf(
                    "invalid_grant", "invalid_refresh_token", "token_expired", "refresh_token_expired",
                    "refresh_token_invalidated", "refresh_token_reused"
                )
            ) throw ExpiredGrant()
            throw SiwcAuth.Failure(
                when (code) {
                    "invalid_client" -> "登录注册信息不可用，请检查客户端配置"
                    else -> "暂时无法完成 ChatGPT 授权，请稍后再试"
                }
            )
        }
        return try {
            TokenVerifier(jwks, System.currentTimeMillis() / 1000L)
                .validate(result.json(), client, nonce, selected, rotating)
        } catch (_: Exception) {
            throw SiwcAuth.Failure("ChatGPT 身份或授权校验失败，请检查系统时间后重试")
        }
    }

    /** Only the pinned HTTPS revocation endpoint advertised by OpenAI may receive this token. */
    suspend fun revoke(selected: Registration): Boolean {
        val refresh = selected.tokens?.refresh ?: return true
        repeat(2) { iteration ->
            try {
                val discovery = request(DISCOVERY)
                if (discovery.status >= 500) throw IOException()
                if (discovery.status != 200) return false
                val config = discovery.json()
                if (config.text("issuer") != ISSUER || config.text("revocation_endpoint") != REVOKE) return false
                val response = request(
                    REVOKE,
                    mapOf("client_id" to selected.client, "token" to refresh, "token_type_hint" to "refresh_token")
                )
                if (response.status < 500) return response.status == 200 && response.content.isBlank()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                // One bounded retry for a transient failure, while the token is still available.
            } catch (_: Exception) {
                return false
            }
            if (iteration == 0) delay(700)
        }
        return false
    }
}
