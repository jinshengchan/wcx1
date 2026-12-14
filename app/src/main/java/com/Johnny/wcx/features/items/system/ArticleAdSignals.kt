package com.Johnny.wcx.features.items.system

import com.google.protobuf.CodedInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** A diagnostic signal, not proof of ad delivery. No packet, article or URL values in output. */
internal object ArticleAdSignals {
    const val MAX_PACKET_BYTES = 512 * 1024
    private val fields = listOf(
        "ad_slot_data", "advertisement_info", "advertisement_num", "no_ad_indicator_info", "check_ad_resp"
    )

    // Match RemoveArticleAds' PB 2.3 envelope and optional four-byte prefix. Do not recursively
    // decode unknown fields, or treat another JSON object somewhere in a packet as the response.
    private fun getBytes(input: CodedInputStream, number: Int): ByteArray? {
        repeat(256) {
            val tag = input.readTag()
            if (tag == 0) return null
            if (tag == (number shl 3 or 2)) return input.readByteArray()
            require((tag and 7) !in 3..4 && input.skipField(tag))
        }
        error("field limit")
    }

    fun response(packet: ByteArray): String {
        if (packet.size > MAX_PACKET_BYTES) return "oversize"
        return runCatching {
            val start = if (packet.size >= 4 && packet[0] == 0.toByte()) 4 else 0
            val input = CodedInputStream.newInstance(packet, start, packet.size - start)
            val outer = getBytes(input, 2) ?: return "no-pb2"
            val json = getBytes(CodedInputStream.newInstance(outer), 3) ?: return "no-pb2.3"
            if (json.size > 192 * 1024) return "json-oversize"
            val root = Json.parseToJsonElement(json.decodeToString(throwOnInvalidSequence = true))
                as? JsonObject ?: return "not-object"
            val keys = fields.filter { root.containsKey(it) }
            if (keys.isEmpty()) return "no-known-fields"
            val populated = listOf("ad_slot_data", "advertisement_info").any {
                (root[it] as? JsonArray)?.isNotEmpty() == true
            } || ((root["advertisement_num"] as? JsonPrimitive)?.intOrNull ?: 0) > 0
            "fields=${keys.joinToString(",")} populated=$populated"
        }.getOrDefault("unreadable")
    }

    // Only literal endpoints are reportable. Other fetch/XHR names, including paths with
    // identifiers, are never returned. A template request is distinct from a data candidate.
    private val candidates = listOf(
        "/mp/getappmsg", "/mp/getappmsgext", "/mp/getappmsgad", "/mp/getappmsgadinfo",
        "/mp/getadvertisement", "/mp/getad", "/mp/ad"
    )

    // Snapshot, not a wrapper around fetch/XHR. Parent Resource Timing cannot show requests
    // made inside a cross-origin child. Do not clear the page's buffer or install observers.
    val pageScript by lazy {
        """
        (function () {
            if (window !== window.top || !/^https?:$/.test(location.protocol) ||
                location.host !== 'mp.weixin.qq.com' ||
                !/^\/(?:s(?:\/[A-Za-z0-9_-]+)?\/?|mp\/appmsg\/show)$/.test(location.pathname)) return '';
            var paths = [${candidates.joinToString(",") { "'$it'" }}];
            var out = ['p1'], seen = Object.create(null);
            function url(name) {
                if (!name || name.length > 8192) return null;
                try {
                    var u = new URL(name, location.href);
                    return /^https?:$/.test(u.protocol) && !u.username && !u.password ? u : null;
                } catch (_) { return null; }
            }
            function template(u) {
                if (!u || u.host !== 'wxa.wxs.qq.com') return '';
                var m = /^\/tmpl\/(q[a-z])\/base_tmpl\.html$/.exec(u.pathname);
                return m ? m[1] : '';
            }
            function once(token, ms) {
                if (seen[token]) return;
                seen[token] = true;
                out.push(token + ':' + Math.max(0, Math.min(999, Math.floor(ms / 1000) || 0)));
            }
            var frames = document.querySelectorAll('iframe[src]');
            for (var i = 0; i < Math.min(frames.length, 64); i++) {
                var f = frames[i], t = template(url(f.getAttribute('src')));
                if (!t) continue;
                var slot = f.parentElement && f.parentElement.tagName === 'MPCPC' ? 'body' :
                    f.closest('.mpda_bottom_container') ? 'footer' :
                    f.closest('.comment-ad-container') ? 'comment' : 'other';
                out.push('d:' + slot + ':' + t);
                if (out.length >= 13) break;
            }
            try {
                var entries = window.performance.getEntriesByType('resource');
                if (entries.length > 256) out.push('limited');
                var other = false;
                for (var j = Math.max(entries.length - 256, 0); j < entries.length; j++) {
                    var e = entries[j], u = url(e.name), name = template(u);
                    if (name) once('t:' + name, e.startTime);
                    if (!u || u.host !== 'mp.weixin.qq.com') continue;
                    if (e.initiatorType !== 'fetch' && e.initiatorType !== 'xmlhttprequest') continue;
                    var index = paths.indexOf(u.pathname);
                    if (index >= 0) once('a:' + index, e.startTime);
                    else other = true;
                }
                if (other) out.push('other-api');
            } catch (_) { out.push('unavailable'); }
            return out.join('|');
        })()
        """.trimIndent()
    }

    // Treat all JS, including code on the article page, as untrusted. Never log arbitrary
    // WebView output, even if the page replaces URL(), getEntriesByType() or array methods.
    private val domToken = Regex("d:(body|footer|comment|other):(q[a-z])")
    private val templateToken = Regex("t:(q[a-z]):([0-9]{1,3})")
    private val apiToken = Regex("a:([0-9]):([0-9]{1,3})")

    fun page(raw: String?): String? {
        if (raw == null || raw.length > 1024) return null
        val parts = raw.removeSurrounding("\"").split('|')
        if (parts.first() != "p1" || parts.size > 50) return null
        val dom = mutableListOf<String>()
        val timing = linkedSetOf<String>()
        for (token in parts.drop(1)) {
            when (token) {
                "other-api", "limited", "unavailable" -> timing += token
                else -> {
                    val slot = domToken.matchEntire(token)
                    val tmpl = templateToken.matchEntire(token)
                    val api = apiToken.matchEntire(token)
                    when {
                        slot != null -> dom += "${slot.groupValues[1]}:${slot.groupValues[2]}"
                        tmpl != null -> timing += "template=wxa.wxs.qq.com/tmpl/${tmpl.groupValues[1]}/base_tmpl.html@${tmpl.groupValues[2]}s"
                        api != null -> {
                            val path = candidates.getOrNull(api.groupValues[1].toInt()) ?: return null
                            timing += "candidate=mp.weixin.qq.com$path@${api.groupValues[2]}s"
                        }
                        else -> return null
                    }
                }
            }
        }
        return "adDom=${dom.joinToString(",").ifEmpty { "none" }} " +
            "timing=${timing.joinToString(",").ifEmpty { "no-match" }} scope=top-only"
    }
}
