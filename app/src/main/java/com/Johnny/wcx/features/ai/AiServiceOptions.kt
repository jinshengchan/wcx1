// Provider defaults based on Johnny520/wcx v349, AiConfigDialog.kt (GPL-3.0).
package com.Johnny.wcx.features.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/** No network access here. Suggestions are labels, not claims that the model is still available. */
internal data class AiServicePreset(
    val label: String, val url: String, val suggestion: String,
    val protocol: AiWireProtocol = AiWireProtocol.CHAT,
    val vision: String = "",
)

internal object AiServiceCatalog {
    val presets = listOf(
        AiServicePreset("DeepSeek", "https://api.deepseek.com/v1", "deepseek-chat"),
        AiServicePreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini", vision = "gpt-4o"),
        AiServicePreset("通义千问", "https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus", vision = "qwen-vl-max"),
        AiServicePreset("智谱 GLM", "https://open.bigmodel.cn/api/paas/v4", "glm-4-flash", vision = "glm-4v"),
        AiServicePreset("Kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k"),
        AiServicePreset("硅基流动", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3"),
        AiServicePreset("豆包", "https://ark.cn-beijing.volces.com/api/v3", ""),
        AiServicePreset("腾讯混元", "https://api.hunyuan.cloud.tencent.com/v1", "hunyuan-turbos-latest"),
        AiServicePreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
        AiServicePreset("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
        AiServicePreset("Mistral", "https://api.mistral.ai/v1", "mistral-small-latest"),
        AiServicePreset("xAI", "https://api.x.ai/v1", "grok-2-latest"),
        AiServicePreset("MiniMax", "https://api.minimax.chat/v1", "MiniMax-Text-01"),
        AiServicePreset("本地 Ollama", "http://127.0.0.1:11434", "llama3.1", AiWireProtocol.OLLAMA),
        AiServicePreset("Anthropic", "https://api.anthropic.com/v1", "claude-3-5-sonnet-latest", AiWireProtocol.ANTHROPIC),
        AiServicePreset("Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.0-flash", AiWireProtocol.GEMINI),
    )

    private fun parsed(raw: String) = raw.trim().removeSuffix("#").let {
        (if ("://" in it) it else "https://$it").toHttpUrlOrNull()
    }?.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null }

    fun origin(raw: String) = parsed(raw)?.let { Triple(it.scheme, it.host, it.port) }
    fun match(raw: String) = origin(raw)?.let { source -> presets.firstOrNull { origin(it.url) == source } }

    fun detect(raw: String): AiWireProtocol? {
        val url = parsed(raw) ?: return null
        val path = url.encodedPath.trimEnd('/')
        return when {
            path.endsWith("/responses") -> AiWireProtocol.RESPONSES
            path.endsWith("/chat/completions") -> AiWireProtocol.CHAT
            path.endsWith("/messages") -> AiWireProtocol.ANTHROPIC
            path.endsWith("/api/chat") || path.endsWith("/api/tags") -> AiWireProtocol.OLLAMA
            path.endsWith(":generateContent") -> AiWireProtocol.GEMINI
            else -> match(raw)?.protocol
        }
    }
}

/** Options are opt-in, per provider. A blank control preserves the original caller's defaults. */
@Serializable
internal data class AiServiceOptions(
    val favorites: List<String> = emptyList(),
    val timeoutSeconds: Int? = null,
    val headers: String = "",
    val topP: Double? = null,
    val seed: Int? = null,
    val stop: List<String> = emptyList(),
    val presencePenalty: Double? = null,
    val frequencyPenalty: Double? = null,
    val jsonMode: Boolean = false,
    val temperature: Double? = null,
    val maxTokens: Int? = null,
) {
    fun checked(): AiServiceOptions = apply {
        require(favorites.size <= 40 && favorites.all { it.isNotBlank() && it.length <= 180 })
        require(timeoutSeconds == null || timeoutSeconds in 5..180)
        require(topP == null || topP in 0.0..1.0)
        require(temperature == null || temperature in 0.0..2.0)
        require(maxTokens == null || maxTokens in 1..4_000_000)
        require(presencePenalty == null || presencePenalty in -2.0..2.0)
        require(frequencyPenalty == null || frequencyPenalty in -2.0..2.0)
        require(stop.size <= 4 && stop.all { it.isNotEmpty() && it.length <= 80 })
        extraHeaders()
    }

    private fun extraHeaders(): List<Pair<String, String>> {
        require(headers.length <= 2048 && '\r' !in headers)
        return headers.lines().filter { it.isNotBlank() }.map { line ->
            val name = line.substringBefore(':').trim()
            val value = line.substringAfter(':', "").trim()
            require(name.matches(Regex("(?:X-[a-z0-9-]{1,60}|OpenAI-Organization|OpenAI-Project|HTTP-Referer)", RegexOption.IGNORE_CASE)))
            require(name.lowercase() !in setOf("x-api-key", "x-goog-api-key", "x-http-method-override", "x-original-url", "x-rewrite-url") &&
                !name.startsWith("x-forwarded", true))
            require(value.isNotEmpty() && value.all { it.code in 32..126 })
            name to value
        }.also { fields ->
            require(fields.size <= 8 && fields.map { it.first.lowercase() }.distinct().size == fields.size)
        }
    }

    fun configure(builder: Request.Builder, https: Boolean): Request.Builder = builder.apply {
        require(https || headers.isBlank())
        for ((name, value) in extraHeaders()) header(name, value)
    }

    fun chat(body: JsonObject): JsonObject = buildJsonObject {
        body.forEach { (k, v) -> put(k, v) }
        topP?.let { put("top_p", it) }
        seed?.let { put("seed", it) }
        if (stop.isNotEmpty()) put("stop", JsonArray(stop.map(::JsonPrimitive)))
        presencePenalty?.let { put("presence_penalty", it) }
        frequencyPenalty?.let { put("frequency_penalty", it) }
        if (jsonMode && "tools" !in body) putJsonObject("response_format") { put("type", "json_object") }
        if ("temperature" !in body) temperature?.let { put("temperature", it) }
        if ("max_tokens" !in body) maxTokens?.let { put("max_tokens", it) }
    }
}

/** Interchange has no provider ID, API key, custom server, raw headers, user prompts or active bindings. */
internal data class AiTemplate(
    val name: String, val url: String, val protocol: AiWireProtocol, val model: String, val options: AiServiceOptions,
) {
    fun encode(): String = buildJsonObject {
        put("format", "wcx-ai-template-1")
        put("name", name.take(40))
        put("apiStyle", protocol.id)
        put("url", AiServiceCatalog.presets.firstOrNull { it.url == url.trim() }?.url.orEmpty())
        put("model", model.trim().take(180))
        put("options", Json.encodeToJsonElement(options.copy(headers = "").checked()))
    }.toString()

    companion object {
        fun decode(raw: String): AiTemplate {
            require(raw.length in 2..32768)
            val o = Json.parseToJsonElement(raw).jsonObject
            fun text(key: String) = o[key]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
            require(text("format") in setOf("", "wcx-ai-template-1"))
            require("apiStyle" in o && "model" in o)
            val protocol = AiWireProtocol.entries.first { it.id == text("apiStyle") }
            val name = text("name").ifBlank { "导入配置" }
            val url = text("url")
            val model = text("model")
            require(name.length <= 40 && url.length <= 1024 && model.length <= 180)
            if (url.isNotBlank()) protocol.endpoint(url, model.ifBlank { "model" })
            val opts = o["options"]?.let {
                Json.decodeFromJsonElement<AiServiceOptions>(it).copy(headers = "")
            } ?: AiServiceOptions(
                favorites = o["favoriteModels"]?.jsonArray?.map { it.jsonPrimitive.content }?.distinct()?.take(40).orEmpty(),
                timeoutSeconds = text("timeoutSeconds").toIntOrNull()?.takeIf { it in 5..180 },
                topP = text("topP").toDoubleOrNull(), seed = text("seed").toIntOrNull(),
                stop = text("stop").split(',').map(String::trim).filter(String::isNotEmpty),
                presencePenalty = text("presencePenalty").toDoubleOrNull(),
                frequencyPenalty = text("frequencyPenalty").toDoubleOrNull(),
                jsonMode = text("jsonMode") == "true",
                temperature = text("temperature").toDoubleOrNull(),
                maxTokens = text("maxTokens").toIntOrNull()?.takeIf { it > 0 },
            )
            return AiTemplate(name, if (protocol == AiWireProtocol.OLLAMA) url.removeSuffix("/v1") else url,
                protocol, model, opts.checked())
        }
    }
}
