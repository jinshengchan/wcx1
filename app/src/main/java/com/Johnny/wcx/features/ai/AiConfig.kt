package com.Johnny.wcx.features.ai

import android.os.Looper
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.items.chat.AIAutoReply
import com.Johnny.wcx.features.items.chat.AiSuggestOverlay
import com.Johnny.wcx.features.items.chat.ReplyProfiles
import com.Johnny.wcx.features.items.chat.SmartReplyClient
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.siwc.SiwcUse
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** Message types used by the business modules adapted from AARCNoa/zhiyou (GPL-3.0). */
internal object AiConfig {
    private const val MASTER_KEY = "ai_workbench_master_enabled"
    private val compatibilityParameters = setOf("thinking", "reasoning_effort", "max_tokens", "temperature")
    val isMasterEnabled: Boolean get() = WePrefs.getBoolOrDef(MASTER_KEY, false)

    fun setMasterEnabled(enabled: Boolean) {
        WePrefs.putBool(MASTER_KEY, enabled)
        if (!enabled) {
            SmartReplyClient.Owner.entries.filter {
                it != SmartReplyClient.Owner.MODELS && it != SmartReplyClient.Owner.TRANSLATION
            }
                .forEach(SmartReplyClient::cancel)
            AIAutoReply.pauseAssistantReplies()
            AiSuggestOverlay.dismiss()
            com.Johnny.wcx.ai.group.GroupDigestRunner.pause()

        }
        com.Johnny.wcx.ai.AiAutoIncrementalScheduler.wake()
        com.Johnny.wcx.ai.group.GroupDigestScheduler.wake()
        com.Johnny.wcx.ai.AiDailyReport.wake()
    }

    enum class Purpose(val key: String, val owner: SmartReplyClient.Owner) {
        FRIEND_PROFILE("friend_profile", SmartReplyClient.Owner.FRIEND_ARCHIVE),
        FRIEND_SUGGEST("friend_profile", SmartReplyClient.Owner.FRIEND_SUGGEST),
        FRIEND_AUTO_REPLY("friend_profile", SmartReplyClient.Owner.FRIEND_AUTO_REPLY),
        TOOLS("tools", SmartReplyClient.Owner.TOOLS),
        GROUP_DIGEST("group_digest", SmartReplyClient.Owner.GROUP_DIGEST),
    }

    enum class ManualKind { INHERIT, API, CHATGPT }

    @Serializable
    data class ManualRoute(
        val kind: ManualKind = ManualKind.INHERIT,
        val providerId: String = "",
        val model: String = "",
    ) {
        fun valid(): Boolean = when (kind) {
            ManualKind.INHERIT, ManualKind.CHATGPT -> providerId.isEmpty() && model.isEmpty()
            ManualKind.API -> providerId.isNotBlank()
        }
    }

    fun apiPurpose(use: SiwcUse): Purpose? = when (use) {
        SiwcUse.SMART_REPLY -> null // its historic, shared ReplyProfiles slot stays in place
        SiwcUse.FRIEND_SUGGEST -> Purpose.FRIEND_SUGGEST
        SiwcUse.GROUP_DIGEST -> Purpose.GROUP_DIGEST
        SiwcUse.TEXT_TOOLS, SiwcUse.DAILY_REPORT -> Purpose.TOOLS
    }

    private fun manualOwner(use: SiwcUse): SmartReplyClient.Owner = when (use) {
        SiwcUse.SMART_REPLY -> SmartReplyClient.Owner.MANUAL
        SiwcUse.FRIEND_SUGGEST -> SmartReplyClient.Owner.FRIEND_SUGGEST
        SiwcUse.GROUP_DIGEST -> SmartReplyClient.Owner.GROUP_MANUAL
        SiwcUse.TEXT_TOOLS -> SmartReplyClient.Owner.TOOLS_MANUAL
        SiwcUse.DAILY_REPORT -> SmartReplyClient.Owner.DAILY_MANUAL
    }

    class Binding internal constructor(
        val id: String,
        val account: String,
        internal val purpose: Purpose,
        internal val providerName: String,
        internal val endpoint: HttpUrl,
        internal val apiKey: String,
        internal val model: String,
        internal val protocol: AiWireProtocol,
        internal val options: AiServiceOptions,
        internal val manualUse: SiwcUse? = null,
    )

    data class Selection(
        val id: String,
        val account: String,
        val providerName: String,
        val model: String,
        val endpointHost: String,
    )

    data class ToolCall(val id: String, val name: String, val arguments: String, val providerPart: JsonObject? = null)

    data class ChatMessage(
        val role: String,
        val content: String? = null,
        val toolCalls: List<ToolCall>? = null,
        val toolCallId: String? = null,
        val imageUrl: String? = null,
        val imageUrls: List<String> = emptyList(),
        val providerOutput: List<JsonObject> = emptyList(),
    ) {
        fun dataImageUrls(): List<String> =
            if (role == "user") (listOfNotNull(imageUrl) + imageUrls)
                .filter { it.startsWith("data:image/jpeg;base64,") }.distinct().take(3) else emptyList()
    }

    data class ChatResult(
        val text: String?,
        val error: String?,
        val toolCalls: List<ToolCall> = emptyList(),
        val finishReason: String? = null,
        val reasoning: String? = null,
        val rejectedImageInput: Boolean = false,
        val rejectedToolInput: Boolean = false,
        val providerOutput: List<JsonObject> = emptyList(),
    )

    internal fun account(): String? = runCatching { WeApi.selfWxId.takeIf { it.isNotBlank() } }.getOrNull()

    private fun pref(account: String, purpose: Purpose) = "ai_workbench_${purpose.key}_${fingerprint(account)}"

    fun providerId(purpose: Purpose): String = account()?.let {
        WePrefs.getStringOrDef(pref(it, purpose), "")
    }.orEmpty()

    fun chooseProvider(purpose: Purpose, id: String, expectedAccount: String? = null): Boolean {
        val account = account()?.takeIf { expectedAccount == null || it == expectedAccount } ?: return false
        if (id.isNotEmpty() && ReplyProfiles.read().providers.none { it.id == id }) return false
        if (account() != account) return false
        val key = pref(account, purpose)
        if (WePrefs.getStringOrDef(key, "") == id) return true
        WePrefs.putString(key, id)
        Purpose.entries.filter { it.key == purpose.key && it != Purpose.FRIEND_SUGGEST }
            .forEach { SmartReplyClient.cancel(it.owner) }
        SiwcUse.entries.filter {
            apiPurpose(it)?.key == purpose.key && manualRoute(it, account)?.kind == ManualKind.INHERIT
        }.forEach { SmartReplyClient.cancel(manualOwner(it)) }
        return true
    }

    // Separate from the original provider keys/fingerprints used by automatic runs.
    private fun manualKey(account: String, use: SiwcUse) = "ai_workbench_manual_${use.name}_${fingerprint(account)}"

    private fun readManual(use: SiwcUse, account: String): ManualRoute? = runCatching {
        val saved = WePrefs.getStringOrDef(manualKey(account, use), "")
        if (saved.isEmpty()) ManualRoute() else Json.decodeFromString<ManualRoute>(saved).takeIf(ManualRoute::valid)
    }.getOrNull()

    fun manualRoute(use: SiwcUse, expectedAccount: String): ManualRoute? {
        if (apiPurpose(use) == null || expectedAccount.isBlank() || account() != expectedAccount) return null
        return readManual(use, expectedAccount).takeIf { account() == expectedAccount }
    }

    fun chooseManual(use: SiwcUse, route: ManualRoute, expectedAccount: String): Boolean {
        if (apiPurpose(use) == null || expectedAccount.isBlank() || account() != expectedAccount || !route.valid()) return false
        if (route.kind == ManualKind.API) {
            val profile = ReplyProfiles.read().providers.firstOrNull { it.id == route.providerId } ?: return false
            if (route.model.isNotEmpty() && route.model !in modelOptions(profile)) return false
        }
        if (account() != expectedAccount) return false
        if (readManual(use, expectedAccount) != route) {
            if (account() != expectedAccount) return false
            val value = if (route.kind == ManualKind.INHERIT) "" else Json.encodeToString(route)
            WePrefs.putString(manualKey(expectedAccount, use), value)
            if (readManual(use, expectedAccount) != route) return false
            SmartReplyClient.cancel(manualOwner(use))
        }
        return true
    }

    fun modelOptions(provider: ReplyProfiles.Provider): List<String> =
        (listOf(provider.model) + provider.options.favorites + provider.models).filter(String::isNotBlank).distinct()

    fun isConfigured(purpose: Purpose): Boolean = bindingId(purpose) != null

    fun bindingId(purpose: Purpose, manualUse: SiwcUse? = null): String? = selection(purpose, manualUse)?.id

    fun selection(purpose: Purpose, manualUse: SiwcUse? = null): Selection? = account()?.let { account ->
        resolve(purpose, account, manualUse)?.takeIf { account() == account }
    }?.let {
        Selection(it.id, it.account, it.providerName, it.model, it.endpoint.host)
    }

    fun capture(purpose: Purpose, manualUse: SiwcUse? = null): Binding? = if (isMasterEnabled) {
        WeDatabaseApi.currentAiAccount()?.let { resolve(purpose, it, manualUse) }
    } else null

    private fun resolve(purpose: Purpose, account: String, manualUse: SiwcUse? = null): Binding? {
        val route = if (manualUse == null) ManualRoute() else {
            if (apiPurpose(manualUse) != purpose) return null
            manualRoute(manualUse, account) ?: return null
        }
        if (route.kind == ManualKind.CHATGPT) return null
        val id = if (route.kind == ManualKind.API) route.providerId else WePrefs.getStringOrDef(pref(account, purpose), "")
        val provider = ReplyProfiles.read().providers.firstOrNull { it.id == id } ?: return null
        if (route.model.isNotEmpty() && route.model !in modelOptions(provider)) return null
        val model = route.model.ifEmpty { provider.model }
        if (!provider.hasCredentials || model.isBlank()) return null
        val endpoint = runCatching { provider.protocol.endpoint(provider.url, model) }.getOrNull() ?: return null
        val fingerprint = if (provider.protocol == AiWireProtocol.CHAT) {
            fingerprint(provider.id, endpoint.toString(), model)
        } else {
            fingerprint(provider.id, endpoint.toString(), model, provider.protocol.id)
        }
        // A custom header may select a different organisation/tenant: require a new schedule consent.
        val idWithHeaders = if (provider.options.headers.isBlank()) fingerprint else this.fingerprint(fingerprint, provider.options.headers)
        return Binding(idWithHeaders, account, purpose, provider.name, endpoint, provider.key, model,
            provider.protocol, provider.options, manualUse)
    }

    private fun fingerprint(vararg fields: String): String = MessageDigest.getInstance("SHA-256")
        .digest(fields.joinToString("\u0000").toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun isCurrent(binding: Binding): Boolean {
        val current = capture(binding.purpose, binding.manualUse) ?: return false
        return current.account == binding.account && current.id == binding.id && current.apiKey == binding.apiKey && current.options == binding.options
    }

    fun chatWithTools(
        messages: List<ChatMessage>,
        tools: JsonArray? = null,
        temperature: Double? = null,
        readTimeoutMs: Int = 60_000,
        purpose: Purpose = Purpose.FRIEND_PROFILE,
        binding: Binding? = null,
    ): ChatResult {
        if (Looper.myLooper() == Looper.getMainLooper()) return ChatResult(null, "请在后台运行 AI 整理")
        return runBlocking { requestWithTools(messages, tools, temperature, readTimeoutMs, purpose, binding) }
    }

    suspend fun requestWithTools(
        messages: List<ChatMessage>,
        tools: JsonArray? = null,
        temperature: Double? = null,
        readTimeoutMs: Int = 60_000,
        purpose: Purpose = Purpose.FRIEND_PROFILE,
        binding: Binding? = null,
        reasoningEffort: ReasoningEffort? = null,
        canContinue: () -> Boolean = { true },
    ): ChatResult = withContext(Dispatchers.IO) {
        if (!isMasterEnabled) return@withContext ChatResult(null, "AI 助手总开关已关闭")
        val selected = binding ?: capture(purpose)
            ?: return@withContext ChatResult(null, "请先选择模型，等待当前微信账号的消息库就绪")
        if (selected.purpose != purpose) {
            return@withContext ChatResult(null, "模型配置或微信账号已变更，请重新启动任务")
        }
        try {
            val replyOptions = when (purpose) {
                Purpose.FRIEND_SUGGEST, Purpose.FRIEND_AUTO_REPLY -> AiReplySettings.read()
                else -> null
            }
            val body = if (selected.protocol == AiWireProtocol.CHAT) {
                selected.options.chat(requestBody(selected.model, messages, tools, temperature, replyOptions, reasoningEffort))
            } else {
                selected.protocol.body(selected.model, messages, tools, replyOptions?.temperature ?: temperature,
                    replyOptions?.maxTokens?.takeIf { it > 0 })
            }
            val hasImageInput = messages.any { it.dataImageUrls().isNotEmpty() }
            val hasToolInput = !tools.isNullOrEmpty() || messages.any { it.toolCallId != null || !it.toolCalls.isNullOrEmpty() }
            val timeout = selected.options.timeoutSeconds?.times(1000) ?: readTimeoutMs
            val response = compatibleRequest(selected, body, timeout, hasImageInput, hasToolInput, canContinue)
            if (response == null) ChatResult(null, "请求授权、模型配置或微信账号已变更，请重新启动任务")
            else if (!isCurrent(selected) || !canContinue()) ChatResult(null, "模型配置或微信账号已变更，请重新启动任务")
            else if (selected.protocol == AiWireProtocol.CHAT) parseResponse(response)
            else selected.protocol.parse(response)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val rejection = e as? SmartReplyClient.Failure
            ChatResult(null, SmartReplyClient.errorText(e),
                rejectedImageInput = rejection?.rejectedImageInput == true,
                rejectedToolInput = rejection?.rejectedToolInput == true)
        }
    }

    private suspend fun compatibleRequest(
        binding: Binding,
        initialBody: JsonObject,
        timeoutMs: Int,
        hasImageInput: Boolean,
        hasToolInput: Boolean,
        canContinue: () -> Boolean,
    ): String? {
        var body = initialBody
        val requestBuilder = binding.options.configure(
            binding.protocol.request(binding.endpoint, binding.apiKey), binding.endpoint.isHttps,
        )
        while (true) {
            val sent = body.keys.intersect(when (binding.protocol) {
                AiWireProtocol.CHAT -> compatibilityParameters
                AiWireProtocol.RESPONSES, AiWireProtocol.ANTHROPIC -> setOf("temperature")
                else -> emptySet()
            })
            val request = requestBuilder
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            currentCoroutineContext().ensureActive()
            if (!isCurrent(binding) || !canContinue()) return null
            try {
                val owner = binding.manualUse?.let(::manualOwner) ?: binding.purpose.owner
                return SmartReplyClient.request(request, owner, timeoutMs, sent, hasImageInput, hasToolInput)
            } catch (failure: SmartReplyClient.Failure) {
                val rejected = sent.intersect(failure.rejectedParameters)
                if (failure.rejectedImageInput || failure.rejectedToolInput || rejected.isEmpty()) throw failure
                // A rejected option can be removed once. Never retry a chargeable or uncertain result.
                body = JsonObject(body - rejected)
            }
        }
    }

    private fun requestBody(
        model: String,
        messages: List<ChatMessage>,
        tools: JsonArray?,
        temperature: Double?,
        replyOptions: AiReplyOptions?,
        reasoningEffort: ReasoningEffort?,
    ) = buildJsonObject {
        put("model", model)
        put("stream", false)
        (replyOptions?.temperature ?: temperature)?.let { put("temperature", it) }
        replyOptions?.maxTokens?.takeIf { it > 0 }?.let { put("max_tokens", it) }
        val effort = (reasoningEffort ?: replyOptions?.effort)?.takeUnless { it == ReasoningEffort.OFF }
        if (effort != null) {
            if (model.substringAfterLast('/').startsWith("deepseek", ignoreCase = true)) {
                put("thinking", buildJsonObject { put("type", "enabled") })
            }
            put("reasoning_effort", effort.id)
        }
        tools?.takeUnless { it.isEmpty() }?.let { put("tools", it) }
        put("messages", buildJsonArray {
            messages.forEach { message ->
                add(buildJsonObject {
                    put("role", message.role)
                    put("content", message.encodedContent())
                    message.toolCallId?.let { put("tool_call_id", it) }
                    message.toolCalls?.takeUnless { it.isEmpty() }?.let { calls ->
                        put("tool_calls", buildJsonArray {
                            calls.forEach { call ->
                                add(buildJsonObject {
                                    put("id", call.id)
                                    put("type", "function")
                                    put("function", buildJsonObject {
                                        put("name", call.name)
                                        put("arguments", call.arguments)
                                    })
                                })
                            }
                        })
                    }
                })
            }
        })
    }

    private fun ChatMessage.encodedContent(): JsonElement {
        val images = dataImageUrls()
        if (images.isEmpty()) return content?.let(::JsonPrimitive) ?: JsonNull
        return buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", content.orEmpty())
            })
            images.forEach { image ->
                add(buildJsonObject {
                    put("type", "image_url")
                    put("image_url", buildJsonObject { put("url", image) })
                })
            }
        }
    }

    private fun parseResponse(raw: String): ChatResult {
        val response = Json.parseToJsonElement(raw) as? JsonObject
        val choice = (response?.get("choices") as? JsonArray)?.firstOrNull() as? JsonObject
            ?: return ChatResult(null, "AI 服务未返回消息内容")
        val message = choice["message"] as? JsonObject
            ?: return ChatResult(null, "AI 服务未返回消息内容")
        val text = message.string("content")?.trim()?.takeIf { it.isNotEmpty() }
        val calls = (message["tool_calls"] as? JsonArray)?.mapNotNull { value ->
            val call = value as? JsonObject ?: return@mapNotNull null
            val function = call["function"] as? JsonObject ?: return@mapNotNull null
            val id = call.string("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = function.string("name")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val arguments = function.string("arguments") ?: return@mapNotNull null
            ToolCall(id, name, arguments)
        }.orEmpty()
        val error = if (text == null && calls.isEmpty()) "AI 服务返回空消息" else null
        val reasoning = message.string("reasoning_content")?.trim()?.take(2_000)?.ifBlank { null }
        return ChatResult(text, error, calls, choice.string("finish_reason"), reasoning)
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}
