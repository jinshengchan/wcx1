// Offline JVM check; compile as a friend of the app with the Compose runtime jars.
package com.Johnny.wcx.features.items.chat

import com.Johnny.wcx.features.ai.AiWireProtocol

fun main() {
    val chat = AiWireProtocol.CHAT
    fun mark(base: String, protocol: AiWireProtocol = chat) = ModelServiceMark.api(base, protocol)
    val direct = listOf(
        "https://api.deepseek.com", "https://api.deepseek.com/v1",
        "https://API.DeepSeek.COM:443", "  https://api.deepseek.com/chat/completions#  ",
    )
    check(direct.all { mark(it) == ModelServiceMark.DEEPSEEK_API })
    check(mark("https://api.deepseek.com/anthropic", AiWireProtocol.ANTHROPIC) == ModelServiceMark.DEEPSEEK_API)
    check(mark("https://api.deepseek.com/responses", AiWireProtocol.RESPONSES) == ModelServiceMark.DEEPSEEK_API)
    check(mark("https://proxy.example/responses", AiWireProtocol.RESPONSES) == ModelServiceMark.GENERIC_API)
    val other = listOf(
        "", "api.deepseek.com", "http://api.deepseek.com", "https://api.deepseek.com:8443",
        "https://api.deepseek.com.evil.example", "https://proxy.example/api.deepseek.com",
        "https://api.deepseek.com@proxy.example", "https://x@api.deepseek.com",
        "https://api.deepseek.com./v1", "https://api.deepseek.com/v1?alias=somewhere",
        "https://api.deepseek.com/#nonempty", "https://api.openai.com/v1", "https://127.0.0.1/v1",
    )
    check(other.all { mark(it) == ModelServiceMark.GENERIC_API })
    for (protocol in setOf(AiWireProtocol.GEMINI, AiWireProtocol.OLLAMA))
        check(mark(direct.first(), protocol) == ModelServiceMark.GENERIC_API)
    check(ModelServiceVectors.chatGpt(true).name == "ChatGPT SIWC white")
    check(ModelServiceVectors.chatGpt(false).name == "ChatGPT SIWC black")
    check(ModelServiceVectors.deepSeek.name == "DeepSeek ICON")
    println("Official service marks: both ChatGPT variants, direct DeepSeek and generic fallback passed.")
}
