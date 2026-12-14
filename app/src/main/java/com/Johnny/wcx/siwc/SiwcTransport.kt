package com.Johnny.wcx.siwc

import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody

/** Dedicated, uncached transport. No caller-supplied URL, fallback, proxy service or API credentials. */
internal object SiwcTransport {
    private const val API = "https://api.openai.com/v1"
    private val client by lazy {
        OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                // Even a 503 + Retry-After: 0 must not replay a confirmed prompt.
                if (chain.request().tag(AtomicBoolean::class.java)?.compareAndSet(false, true) != true)
                    throw IOException("Replay blocked")
                chain.proceed(chain.request())
            }.build()
    }

    private fun request(token: String, path: String, accept: String): Request.Builder =
        Request.Builder().url("$API/$path").header("Authorization", "Bearer $token")
            .header("Accept", accept).header("Cache-Control", "no-store")
            .tag(AtomicBoolean::class.java, AtomicBoolean())

    suspend fun models(token: String): List<SiwcModel> =
        execute(request(token, "models", "application/json").get().build()) { body ->
            val source = body.source()
            if (source.request(4L * SiwcProtocol.MAX_FRAME + 1L)) throw SiwcFailure(SiwcIssue.MODELS)
            SiwcProtocol.models(source.readUtf8())
        }

    suspend fun generate(token: String, model: SiwcModel, selected: String?): String =
        respond(token, SiwcProtocol.payload(model, selected))

    suspend fun generateText(token: String, model: SiwcModel, task: SiwcTextTask, preview: String): String =
        respond(token, SiwcProtocol.textTaskPayload(model, task, preview))

    private suspend fun respond(token: String, payload: String): String {
        val req = request(token, "responses", "text/event-stream")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
        return execute(req) { body ->
            if (body.contentType()?.let { it.type == "text" && it.subtype == "event-stream" } != true)
                throw SiwcFailure(SiwcIssue.INCOMPLETE)
            val source = body.source()
            SiwcProtocol.completedText {
                if (source.exhausted()) null else source.readUtf8LineStrict(SiwcProtocol.MAX_FRAME.toLong())
            }
        }
    }

    private suspend fun <T> execute(request: Request, parse: (ResponseBody) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(SiwcFailure(SiwcIssue.NETWORK))
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val value = response.use {
                            if (!it.isSuccessful) {
                                val detail = runCatching {
                                    val source = it.body.source()
                                    if (source.request(16_385)) "" else source.readUtf8()
                                }.getOrDefault("")
                                throw SiwcProtocol.httpError(it.code, detail)
                            }
                            parse(it.body)
                        }
                        continuation.resume(value)
                    } catch (e: Exception) {
                        continuation.resumeWithException(e as? SiwcFailure ?: SiwcFailure(SiwcIssue.NETWORK))
                    }
                }
            })
        }
}
