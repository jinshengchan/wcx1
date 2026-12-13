package com.Johnny.wcx.features.items.chat

/** Temporary pseudonyms are scoped to one request. No extra member queries and no outgoing account IDs. */
internal class ReplySpeakers {
    private val aliases = mutableMapOf<String, Int>()

    fun render(raw: String, text: String = body(raw)): String {
        if (text.isBlank()) return ""
        val sender = raw.substringBefore(":\n", "").takeIf { it.isNotBlank() && it.length <= 256 }
        val name = if (sender == null) "群成员" else "成员" + aliases.getOrPut(sender) { aliases.size + 1 }
        return "【" + name + "】" + text
    }

    companion object {
        fun body(raw: String) = raw.substringAfter(":\n", raw)
    }
}
