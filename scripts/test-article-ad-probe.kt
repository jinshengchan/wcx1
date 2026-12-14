// Compile with ArticleAdSignals.kt, protobuf-javalite and kotlinx-serialization-json/core.
// Optionally pass a file to export the *actual* script for test-article-ad-probe.cjs.
package com.Johnny.wcx.features.items.system

import com.google.protobuf.CodedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File

private fun field(number: Int, bytes: ByteArray): ByteArray {
    val dest = ByteArrayOutputStream()
    val out = CodedOutputStream.newInstance(dest)
    out.writeByteArray(number, bytes)
    out.flush()
    return dest.toByteArray()
}

private fun wrap(json: String) = field(2, field(3, json.encodeToByteArray()))

fun main(args: Array<String>) {
    val source = ArticleAdSignals
    val packet = wrap("""{"ad_slot_data":[{"id":"PRIVATE"}],"advertisement_info":[],"advertisement_num":0,"extra":"PRIVATE"}""")
    val expected = "fields=ad_slot_data,advertisement_info,advertisement_num populated=true"
    for (bytes in listOf(packet, byteArrayOf(0, 1, 2, 3) + packet, field(4, packet) + packet)) {
        val original = bytes.copyOf()
        check(source.response(bytes) == expected)
        check(bytes.contentEquals(original))
    }
    check(source.response(wrap("""{"advertisement_info":["PRIVATE"]}""")) == "fields=advertisement_info populated=true")
    check(source.response(wrap("""{"advertisement_num":2}""")) == "fields=advertisement_num populated=true")
    check(source.response(wrap("""{"advertisement_num":0,"ad_slot_data":[],"advertisement_info":[]}""")).endsWith("populated=false"))
    check(source.response(wrap("""{"no_ad_indicator_info":[1],"check_ad_resp":{"key":"PRIVATE"}}""")).endsWith("populated=false"))
    check(source.response(wrap("""{"not_an_ad":"advertisement_num","data":{"advertisement_info":[1]}}""")) == "no-known-fields")
    check(source.response(field(4, packet)) == "no-pb2")
    check(source.response(field(2, field(4, packet))) == "no-pb2.3")
    check(source.response(wrap("[]")) == "not-object")
    check(source.response(wrap("{PRIVATE:")) == "unreadable")
    check(source.response(field(2, field(3, byteArrayOf(-1)))) == "unreadable")
    check(source.response(byteArrayOf(11,12)) == "unreadable")
    check(source.response(byteArrayOf(18,127)) == "unreadable")
    check(source.response(wrap(" ".repeat(192 * 1024 + 1))) == "json-oversize")
    check(source.response(ByteArray(source.MAX_PACKET_BYTES + 1)) == "oversize")
    check(source.page("p1") == "adDom=none timing=no-match scope=top-only")
    val page = source.page("\"p1|d:body:qj|d:comment:qj|t:qj:4|a:1:2|other-api\"")!!
    check(page.contains("body:qj,comment:qj") && page.contains("template=wxa.wxs.qq.com/tmpl/qj/base_tmpl.html@4s"))
    check(page.contains("candidate=mp.weixin.qq.com/mp/getappmsgext@2s") && page.endsWith("scope=top-only"))
    for (bad in listOf(null, "", "null", "p1|PRIVATE", "p1|a:9:0", "p1|t:qx:3000", "p1|d:body:qj\nPRIVATE",
            "p1|a:0:1?token=PRIVATE", "p1|d:article:qj", "p1|t:ab:3", "p1" + "|limited".repeat(55), "X".repeat(1025))) {
        check(source.page(bad) == null)
    }
    if (args.size == 1) File(args[0]).writeText(source.pageScript)
    println("PASS: bounded read-only 21909 PB 2.3 and fixed-vocabulary WebView summaries.")
}
