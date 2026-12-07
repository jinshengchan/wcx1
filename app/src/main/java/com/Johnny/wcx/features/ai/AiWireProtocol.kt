package com.Johnny.wcx.features.ai

import com.Johnny.wcx.features.ai.AiConfig.ChatMessage
import com.Johnny.wcx.features.ai.AiConfig.ChatResult
import com.Johnny.wcx.features.ai.AiConfig.ToolCall
import com.Johnny.wcx.features.items.chat.SmartReplyClient
import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

internal enum class AiWireProtocol(val id: String, val label: String) {
    CHAT("chat", "OpenAI Chat Completions"),
    RESPONSES("responses", "OpenAI Responses"),
    ANTHROPIC("anthropic", "Anthropic Messages"),
    GEMINI("gemini", "Gemini GenerateContent"),
    OLLAMA("ollama", "Ollama Chat"),
    ;

    fun endpoint(raw: String, model: String = "", models: Boolean = false): HttpUrl {
        if (this == CHAT) return SmartReplyClient.endpoint(raw, models)
        val text = raw.trim().removeSuffix("#")
        val url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull()
            ?: throw SmartReplyClient.Failure("API 地址无效")
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null ||
            (!url.isHttps && (this != OLLAMA || !isLocalOllamaHost(url.host)))) {
            throw SmartReplyClient.Failure("请填写 HTTPS API 地址。Ollama 仅允许内网地址使用 HTTP。")
        }
        val path = url.encodedPath.trimEnd('/')
        if (!models && raw.trim().endsWith('#')) return url
        val base = when (this) {
            RESPONSES -> path.removeSuffix("/responses").removeSuffix("/models").ifEmpty { "/v1" }
            ANTHROPIC -> path.removeSuffix("/messages").removeSuffix("/models").ifEmpty { "/v1" }
            GEMINI -> path.substringBefore("/models/").removeSuffix("/models").ifEmpty { "/v1beta" }
            OLLAMA -> path.removeSuffix("/api/chat").removeSuffix("/api/tags").removeSuffix("/api")
            CHAT -> error("Chat endpoint handled above")
        }
        val builder = url.newBuilder().encodedPath(base.ifEmpty { "/" })
        return when {
            models -> builder.encodedPath(base + if (this == OLLAMA) "/api/tags" else "/models").build()
            this == GEMINI -> {
                val modelId = model.trim().removePrefix("models/")
                require(modelId.isNotEmpty() && modelId != "." && modelId != ".." && '/' !in modelId) { "Gemini 模型名称无效" }
                builder.encodedPath("$base/models").addPathSegment("$modelId:generateContent").build()
            }
            else -> builder.encodedPath(base + when (this) {
                RESPONSES -> "/responses"
                ANTHROPIC -> "/messages"
                OLLAMA -> "/api/chat"
                CHAT -> error("Chat endpoint handled above")
            }).build()
        }
    }

    fun request(endpoint: HttpUrl, key: String): Request.Builder {
        if (key.isNotBlank() && !endpoint.isHttps) throw SmartReplyClient.Failure("使用 API Key 时请填写 HTTPS 地址")
        return Request.Builder().url(endpoint).apply {
            when (this@AiWireProtocol) {
                ANTHROPIC -> header("x-api-key", key).header("anthropic-version", "2023-06-01")
                GEMINI -> header("x-goog-api-key", key)
                else -> if (key.isNotBlank()) header("Authorization", "Bearer $key")
            }
        }
    }

    fun modelIds(raw: String): List<String> {
        if (this == CHAT || this == RESPONSES || this == ANTHROPIC) return SmartReplyClient.parseModelIds(raw)
        val response = Json.parseToJsonElement(raw).jsonObject
        val field = if (this == GEMINI) "name" else "model"
        return response.objects("models").mapNotNull { entry ->
            if (this == GEMINI && entry["supportedGenerationMethods"] is JsonArray &&
                JsonPrimitive("generateContent") !in entry["supportedGenerationMethods"]!!.jsonArray) return@mapNotNull null
            (entry.text(field) ?: entry.text("name"))?.trim()?.removePrefix("models/")?.takeIf(String::isNotBlank)
        }.distinct().take(200)
    }

    fun body(model: String, messages: List<ChatMessage>, tools: JsonArray?, temperature: Double?, maxTokens: Int?): JsonObject =
        buildJsonObject {
            if (this@AiWireProtocol != GEMINI) put("model", model)
            when (this@AiWireProtocol) {
                RESPONSES -> {
                    put("store", false)
                    put("stream", false)
                    put("input", JsonArray(messages.flatMap(::responsesInput)))
                    maxTokens?.let { put("max_output_tokens", it) }
                    // Reasoning models commonly reject temperature; omit the knob for known reasoning-only families.
                    val family = model.substringAfterLast('/').lowercase()
                    if (!(family.startsWith("gpt-5") || family.startsWith("gpt-6") || family.matches(Regex("o[1-9].*")))) {
                        temperature?.let { put("temperature", it) }
                    }
                    val functions = tools.functions()
                    if (functions.isNotEmpty()) put("tools", buildJsonArray {
                        functions.forEach {
                            add(JsonObject(it + ("type" to JsonPrimitive("function")) + ("strict" to JsonPrimitive(false))))
                        }
                    })
                }
                ANTHROPIC -> {
                    put("max_tokens", maxTokens ?: 4096)
                    temperature?.let { put("temperature", it.coerceIn(0.0, 1.0)) }
                    systemText(messages)?.let { put("system", it) }
                    put("messages", anthropicMessages(messages))
                    val functions = tools.functions()
                    if (functions.isNotEmpty()) put("tools", buildJsonArray {
                        functions.forEach { function -> add(buildJsonObject {
                            put("name", function.text("name").orEmpty())
                            function.text("description")?.let { put("description", it) }
                            put("input_schema", function["parameters"] ?: emptySchema)
                        }) }
                    })
                }
                GEMINI -> {
                    systemText(messages)?.let { put("systemInstruction", geminiContent(null, listOf(textPart(it)))) }
                    put("contents", geminiMessages(messages))
                    if (temperature != null || maxTokens != null) put("generationConfig", buildJsonObject {
                        temperature?.let { put("temperature", it) }
                        maxTokens?.let { put("maxOutputTokens", it) }
                    })
                    val functions = tools.functions()
                    if (functions.isNotEmpty()) putJsonArray("tools") {
                        add(buildJsonObject { put("functionDeclarations", JsonArray(functions)) })
                    }
                }
                OLLAMA -> {
                    put("stream", false)
                    put("messages", ollamaMessages(messages))
                    if (temperature != null || maxTokens != null) put("options", buildJsonObject {
                        temperature?.let { put("temperature", it) }
                        maxTokens?.let { put("num_predict", it) }
                    })
                    if (!tools.isNullOrEmpty()) put("tools", tools)
                }
                CHAT -> error("Chat Completions is encoded by the caller")
            }
        }

    fun parse(raw: String): ChatResult {
        val response = Json.parseToJsonElement(raw).jsonObject
        return when (this) {
            RESPONSES -> {
                val output = response.objects("output")
                val text = output.filter { it.text("type") == "message" }.flatMap { it.objects("content") }
                    .filter { it.text("type") == "output_text" }.mapNotNull { it.text("text") }.joinToString("\n")
                val calls = output.filter { it.text("type") == "function_call" }.mapNotNull {
                    toolCall(it.text("call_id"), it.text("name"), it.text("arguments"))
                }
                val finish = when (response.text("status")) {
                    "incomplete" -> response.obj("incomplete_details")?.text("reason") ?: "incomplete"
                    "failed", "cancelled" -> return ChatResult(null, "AI 服务未完成请求")
                    else -> null
                }
                val replay = if (calls.isEmpty()) emptyList() else output.mapNotNull { item ->
                    when (item.text("type")) {
                        "reasoning" -> item.takeIf { !it.text("encrypted_content").isNullOrBlank() }
                        "message" -> JsonObject(item - "id" + ("role" to JsonPrimitive("assistant")))
                        "function_call" -> JsonObject(item - "id")
                        else -> null
                    }
                }
                result(text.ifBlank { response.text("output_text") }, calls, finish).copy(providerOutput = replay)
            }
            ANTHROPIC -> {
                val blocks = response.objects("content")
                val text = blocks.filter { it.text("type") == "text" }.mapNotNull { it.text("text") }.joinToString("\n")
                val calls = blocks.filter { it.text("type") == "tool_use" }.mapNotNull {
                    toolCall(it.text("id"), it.text("name"), it.obj("input")?.toString())
                }
                result(text, calls, response.text("stop_reason"), blocks.firstOrNull { it.text("type") == "thinking" }?.text("thinking"))
            }
            GEMINI -> {
                val candidate = response.objects("candidates").firstOrNull()
                val parts = candidate?.obj("content")?.objects("parts").orEmpty()
                val text = parts.filter { it["thought"] != JsonPrimitive(true) }.mapNotNull { it.text("text") }.joinToString("\n")
                val calls = parts.mapIndexedNotNull { index, part ->
                    val call = part.obj("functionCall") ?: return@mapIndexedNotNull null
                    toolCall(call.text("id") ?: "gemini-$index", call.text("name"), (call.obj("args") ?: emptyObject).toString(), part)
                }
                val finish = candidate?.text("finishReason") ?: response.obj("promptFeedback")?.text("blockReason")
                result(text, calls, finish, parts.filter { it["thought"] == JsonPrimitive(true) }.mapNotNull { it.text("text") }.joinToString("\n"))
                    .copy(providerOutput = parts.takeIf { calls.isNotEmpty() }.orEmpty())
            }
            OLLAMA -> {
                val message = response.obj("message")
                val calls = message?.objects("tool_calls").orEmpty().mapIndexedNotNull { index, call ->
                    val function = call.obj("function") ?: return@mapIndexedNotNull null
                    val args = function.obj("arguments")?.toString() ?: function.text("arguments")
                    toolCall("ollama-$index", function.text("name"), args)
                }
                result(message?.text("content"), calls, response.text("done_reason"), message?.text("thinking"))
            }
            CHAT -> error("Chat Completions is decoded by the caller")
        }
    }

    private fun result(text: String?, calls: List<ToolCall>, finish: String?, reasoning: String? = null): ChatResult {
        val clean = text?.trim()?.takeIf(String::isNotEmpty)
        val stop = when (finish?.lowercase()) {
            "max_tokens", "max_output_tokens", "length", "incomplete" -> "length"
            "safety", "recitation", "prohibited_content", "blocklist", "spii", "refusal", "content_filter" -> "content_filter"
            "tool_use", "tool_calls" -> "tool_calls"
            else -> finish
        }
        val error = when {
            stop == "length" -> "模型回复未生成完整，请重试或提高输出上限"
            stop == "content_filter" -> "模型未返回可用回复，请调整模型或稍后重试"
            clean == null && calls.isEmpty() -> "AI 服务返回空消息"
            else -> null
        }
        return ChatResult(clean, error, calls, stop, reasoning?.trim()?.take(2_000)?.ifBlank { null })
    }

    companion object {
        private val emptyObject = JsonObject(emptyMap())
        private val emptySchema = buildJsonObject { put("type", "object"); put("properties", emptyObject) }

        private fun isLocalOllamaHost(host: String): Boolean {
            if (host == "localhost" || host == "::1") return true
            val segments = host.split('.')
            if (segments.size != 4) return false
            val parts = segments.map { segment ->
                segment.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == segment } ?: return false
            }
            return parts[0] == 10 || parts[0] == 127 ||
                (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31)
        }

        private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.obj(key: String) = get(key) as? JsonObject
        private fun JsonObject.objects(key: String) = (get(key) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
        private fun JsonArray?.functions() = this?.filterIsInstance<JsonObject>()?.mapNotNull { it.obj("function") }.orEmpty()
        private fun systemText(messages: List<ChatMessage>) = messages.filter { it.role == "system" }
            .mapNotNull { it.content }.joinToString("\n\n").takeIf(String::isNotBlank)
        private fun arguments(json: String) = Json.parseToJsonElement(json) as? JsonObject ?: emptyObject
        private fun toolCall(id: String?, name: String?, arguments: String?, providerPart: JsonObject? = null): ToolCall? {
            if (id.isNullOrBlank() || name.isNullOrBlank() || arguments == null) return null
            return ToolCall(id, name, arguments, providerPart)
        }

        private fun textPart(text: String) = buildJsonObject { put("text", text) }

        private fun responsesInput(message: ChatMessage): List<JsonObject> = buildList {
            if (message.role == "assistant" && message.providerOutput.isNotEmpty()) {
                addAll(message.providerOutput)
                return@buildList
            }
            if (message.role == "tool") {
                add(buildJsonObject {
                    put("type", "function_call_output")
                    put("call_id", requireNotNull(message.toolCallId))
                    put("output", message.content.orEmpty())
                })
                return@buildList
            }
            if (message.content != null || message.dataImageUrls().isNotEmpty()) add(buildJsonObject {
                put("role", message.role)
                putJsonArray("content") {
                    message.content?.let { text -> add(buildJsonObject {
                        put("type", if (message.role == "assistant") "output_text" else "input_text")
                        put("text", text)
                    }) }
                    message.dataImageUrls().forEach { image -> add(buildJsonObject {
                        put("type", "input_image"); put("image_url", image); put("detail", "auto")
                    }) }
                }
            })
            message.toolCalls.orEmpty().forEach { call -> add(buildJsonObject {
                put("type", "function_call"); put("call_id", call.id)
                put("name", call.name); put("arguments", call.arguments)
            }) }
        }

        private fun anthropicMessages(messages: List<ChatMessage>): JsonArray {
            val turns = mutableListOf<Pair<String, MutableList<JsonObject>>>()
            messages.filter { it.role != "system" }.forEach { message ->
                val role = if (message.role == "tool") "user" else message.role
                val blocks = buildList {
                    if (message.role == "tool") add(buildJsonObject {
                        put("type", "tool_result"); put("tool_use_id", requireNotNull(message.toolCallId))
                        put("content", message.content.orEmpty())
                    }) else {
                        message.content?.takeIf(String::isNotEmpty)?.let { text -> add(buildJsonObject {
                            put("type", "text"); put("text", text)
                        }) }
                        message.dataImageUrls().forEach { image -> add(buildJsonObject {
                            put("type", "image"); putJsonObject("source") {
                                put("type", "base64"); put("media_type", "image/jpeg"); put("data", image.substringAfter(','))
                            }
                        }) }
                        message.toolCalls.orEmpty().forEach { call -> add(buildJsonObject {
                            put("type", "tool_use"); put("id", call.id); put("name", call.name)
                            put("input", arguments(call.arguments))
                        }) }
                    }
                }
                if (blocks.isNotEmpty()) {
                    val previous = turns.lastOrNull()
                    if (previous?.first == role) previous.second.addAll(blocks)
                    else turns += role to blocks.toMutableList()
                }
            }
            return JsonArray(turns.map { (role, blocks) -> buildJsonObject {
                put("role", role)
                put("content", JsonArray(blocks))
            } })
        }

        private fun geminiContent(role: String?, parts: List<JsonObject>) = buildJsonObject {
            role?.let { put("role", it) }; put("parts", JsonArray(parts))
        }

        private fun geminiMessages(messages: List<ChatMessage>): JsonArray = buildJsonArray {
            val calls = mutableMapOf<String, ToolCall>()
            var pendingResults = mutableListOf<JsonObject>()
            messages.filter { it.role != "system" }.forEach { message ->
                if (message.role == "tool") {
                    val call = checkNotNull(calls[message.toolCallId])
                    pendingResults += buildJsonObject { putJsonObject("functionResponse") {
                        put("name", call.name)
                        call.providerPart?.obj("functionCall")?.text("id")?.let { put("id", it) }
                        putJsonObject("response") { put("result", message.content.orEmpty()) }
                    } }
                } else {
                    if (pendingResults.isNotEmpty()) {
                        add(geminiContent("user", pendingResults)); pendingResults = mutableListOf()
                    }
                    message.toolCalls.orEmpty().forEach { calls[it.id] = it }
                    val parts = message.providerOutput.ifEmpty { buildList {
                        message.content?.takeIf(String::isNotEmpty)?.let { add(textPart(it)) }
                        message.dataImageUrls().forEach { image -> add(buildJsonObject {
                            putJsonObject("inlineData") {
                                put("mimeType", "image/jpeg"); put("data", image.substringAfter(','))
                            }
                        }) }
                        message.toolCalls.orEmpty().forEach { call ->
                            add(call.providerPart ?: buildJsonObject { putJsonObject("functionCall") {
                                put("name", call.name); put("args", arguments(call.arguments))
                            } })
                        }
                    } }
                    if (parts.isNotEmpty()) add(geminiContent(if (message.role == "assistant") "model" else "user", parts))
                }
            }
            if (pendingResults.isNotEmpty()) add(geminiContent("user", pendingResults))
        }

        private fun ollamaMessages(messages: List<ChatMessage>): JsonArray = buildJsonArray {
            val calls = mutableMapOf<String, ToolCall>()
            messages.forEach { message -> add(buildJsonObject {
                put("role", message.role); put("content", message.content.orEmpty())
                message.dataImageUrls().takeIf { it.isNotEmpty() }?.let { images ->
                    put("images", JsonArray(images.map { JsonPrimitive(it.substringAfter(',')) }))
                }
                if (message.role == "tool") put("tool_name", checkNotNull(calls[message.toolCallId]).name)
                message.toolCalls?.takeIf { it.isNotEmpty() }?.let { toolCalls ->
                    putJsonArray("tool_calls") { toolCalls.forEach { call ->
                        calls[call.id] = call
                        add(buildJsonObject { putJsonObject("function") {
                            put("name", call.name); put("arguments", arguments(call.arguments))
                        } })
                    } }
                }
            }) }
        }
    }
}
