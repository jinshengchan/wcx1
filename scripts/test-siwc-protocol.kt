// Compile alongside siwc/{SiwcProtocol,SiwcUse,SiwcTextTask}.kt with the app's kotlinx-serialization-json JVM classpath.
// Only synthetic data, never contacts OpenAI or reads a login.
package com.Johnny.wcx.siwc

import kotlinx.serialization.json.*

fun main() {
    val p = SiwcProtocol
    val provider = """{"models":[
        {"slug":"a-3","display_name":"First","visibility":"list"},
        {"slug":"b-2","display_name":"Hidden","visibility":"hide"},
        {"slug":"a-3","display_name":"Duplicate","visibility":"list"},
        {"slug":"c-1","display_name":"Second","visibility":"list"},
        {"slug":"bad/slug","display_name":"bad","visibility":"list"}]}"""
    val models = p.models(provider)
    check(models == listOf(SiwcModel("a-3", "First"), SiwcModel("c-1", "Second")))
    fun fail(expected: SiwcIssue, test: () -> Unit) {
        val exception = runCatching(test).exceptionOrNull()
        check(exception is SiwcFailure && exception.issue == expected)
        check("sensitive" !in exception.message.orEmpty())
    }
    fail(SiwcIssue.MODELS) { p.models("""{"data":[{"id":"a-3"}]}""") }
    fail(SiwcIssue.MODELS) { p.models("""{"models":[]}""") }
    val text = "今晚有空吗？\n\"sensitive\""
    for (source in listOf(null, text)) {
        val body = Json.parseToJsonElement(p.payload(models.last(), source)).jsonObject
        check(body.keys == setOf("model", "store", "stream", "input") +
            if (source == null) emptySet() else setOf("instructions"))
        check(body["model"] == JsonPrimitive("c-1"))
        check(body["store"] == JsonPrimitive(false) && body["stream"] == JsonPrimitive(true))
        val item = body.getValue("input").jsonArray.single().jsonObject
        check(item.keys == setOf("content", "role") && item["role"] == JsonPrimitive("user"))
        check(item["content"] == JsonPrimitive(source ?: "请只回复 OK"))
    }
    for (bad in listOf("", " ", "a".repeat(4097), "bad\u202Econtrol", "\u0000")) {
        fail(SiwcIssue.SIZE) { p.payload(models.first(), bad) }
    }
    val material = "  已取得分享许可的片段\n"
    for (task in SiwcTextTask.entries) {
        val body = Json.parseToJsonElement(p.textTaskPayload(models.first(), task, material)).jsonObject
        check(body.keys == setOf("model", "store", "stream", "instructions", "input"))
        check(body["store"] == JsonPrimitive(false) && body["instructions"] == JsonPrimitive(task.prompt))
        val input = body.getValue("input").jsonArray.single().jsonObject
        check(input["content"] == JsonPrimitive(material) && input["role"] == JsonPrimitive("user"))
        for (bad in listOf("", "a".repeat(4097), "x\u202E", "x\u200B", "x\r"))
            fail(SiwcIssue.SIZE) { p.textTaskPayload(models.first(), task, bad) }
    }
    val first = """{"type":"response.output_text.delta","delta":"sensitive"}"""
    val last = """{"type":"response.completed","response":{"status":"completed","error":null}}"""
    val finalOutput = """{"type":"response.completed","response":{"status":"completed","output":[{"type":"message","role":"assistant","status":"completed","content":[{"type":"output_text","text":"final"}]}]}}"""
    fun stream(vararg frames: String): String {
        val lines = frames.flatMap { listOf(": heartbeat", "data: $it", "") }.iterator()
        return p.completedText { if (lines.hasNext()) lines.next() else null }
    }
    check(stream(first, last) == "sensitive")
    check(stream(first, finalOutput) == "final")
    check(stream(finalOutput) == "final")
    fail(SiwcIssue.INCOMPLETE) { stream(first) }
    fail(SiwcIssue.INCOMPLETE) { stream(first, "[DONE]") }
    fail(SiwcIssue.INCOMPLETE) { stream(first, """{"type":"response.incomplete"}""") }
    fail(SiwcIssue.INCOMPLETE) { stream(first, """{"type":"response.output_text.done"}""") }
    fail(SiwcIssue.INCOMPLETE) { stream(last) }
    fail(SiwcIssue.INCOMPLETE) { stream(first, finalOutput.replace("output_text", "refusal")) }
    fail(SiwcIssue.INCOMPLETE) { stream(first, finalOutput.replace("completed\",\"content", "incomplete\",\"content")) }
    fail(SiwcIssue.INCOMPLETE) { stream(first, last.replace("status\":\"completed", "status\":\"incomplete")) }
    fail(SiwcIssue.INCOMPLETE) { stream(first, "{sensitive}") }
    fail(SiwcIssue.SERVICE) { stream(first, """{"type":"response.failed"}""") }
    fail(SiwcIssue.LIMIT) { stream(first, """{"type":"response.failed","response":{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}}""") }
    fail(SiwcIssue.SCOPE) { stream(first, """{"type":"error","code":"subscription_sharing_user_not_eligible"}""") }
    check(p.httpError(401, "sensitive").issue == SiwcIssue.LOGIN)
    check(p.httpError(403, """{"detail":"sensitive"}""").issue == SiwcIssue.SCOPE)
    check(p.httpError(503, "sensitive").issue == SiwcIssue.TEMPORARY)
    check(p.httpError(429, """{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}""").issue == SiwcIssue.LIMIT)
    println("SIWC: catalog, request allow-list, SSE completion, partial/error rejection passed.")
}
