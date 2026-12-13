package com.Johnny.wcx.features.items.chat

/** One immutable snapshot for the list query; tab changes must never mix id, type and predicate. */
internal data class ConversationTabFilter(
    val id: String,
    val owner: String,
    val predicate: String,
    val expandSubscriptions: Boolean,
) {
    fun restoredId(account: String, ids: List<String>): String? =
        id.takeIf { owner.isNotBlank() && owner == account && id in ids }

    /**
     * Filter only the home list, not a conversation lookup or the contents of an opened folder.
     * Do not touch SELECT columns, SQL strings, or sort keys: callers read the original parentRef.
     */
    fun rewrite(sql: String, folderPrefix: String, hidden: Set<String>): String? {
        if (!sql.contains("rconversation", ignoreCase = true) ||
            !sql.contains("conversationTime", ignoreCase = true) ||
            !sql.contains("unReadCount", ignoreCase = true) ||
            sql.contains(folderPrefix, ignoreCase = true) || sql.contains("conversationboxservice", ignoreCase = true)
        ) return null
        // Offsets into this mask are also offsets into the original SQL (including Unicode literals).
        val masked = quoted.replace(sql) { " ".repeat(it.value.length) }
        val source = fromTable.find(masked) ?: return null
        val projection = masked.substring(0, source.range.first)
        if (!selectKeyword.containsMatchIn(projection) ||
            aggregate.containsMatchIn(projection) || unsupported.containsMatchIn(masked) ||
            !projection.contains("unReadCount", ignoreCase = true) ||
            !projection.contains("conversationTime", ignoreCase = true)
        ) return null
        val afterFrom = source.range.last + 1
        val tail = suffix.find(masked, afterFrom)?.range?.first ?: sql.length
        val where = whereKeyword.find(masked, afterFrom)?.takeIf { it.range.first < tail }
        val whereStart = where?.range?.last?.plus(1) ?: tail
        val clause = sql.substring(whereStart, tail)
        val mask = masked.substring(whereStart, tail)
        if (exactUsername.containsMatchIn(mask)) return null
        val rootTests = rootParent.findAll(clause).filter {
            // Reject root markers that only occur in string literals.
            !mask[it.range.first].isWhitespace()
        }.toList()
        if (rootTests.isEmpty() && (parentRef.containsMatchIn(mask) ||
                !projection.contains("digestUser", ignoreCase = true))) return null

        val adjusted = if (expandSubscriptions && rootTests.isNotEmpty()) {
            val buffer = StringBuilder(clause)
            for (test in rootTests.asReversed()) {
                buffer.replace(test.range.first, test.range.last + 1,
                    "(${test.value} OR rconversation.parentRef IN ($folded))")
            }
            buffer.toString()
        } else clause

        val excluded = if (hidden.isEmpty()) "" else " AND rconversation.username NOT IN (${quote(hidden)})"
        val original = if (where == null) "" else "(${adjusted.trim()}) AND "
        val prefix = sql.substring(0, where?.range?.first ?: tail).trimEnd()
        return "$prefix WHERE $original($predicate)$excluded " + sql.substring(tail)
    }

    companion object {
        private const val folded = "'officialaccounts','service_officialaccounts'"
        const val OFFICIALS = "rconversation.username GLOB 'gh_*' OR rconversation.username IN ($folded)"
        private val quoted = Regex("""'(?:''|[^'])*+'|"(?:""|[^"])*+"|`[^`]*`|\[[^]]*]""")
        private val selectKeyword = Regex("""(?i)^\s*select\b""")
        private val fromTable = Regex("""(?i)\bfrom\s+rconversation\b(?=\s*(?:where\b|order\b|group\b|limit\b|left\b|inner\b|join\b|;|$))""")
        private val aggregate = Regex("""(?i)\b(?:count|sum|avg|min|max)\s*\(""")
        private val unsupported = Regex("""(?i)\b(?:union|except|intersect)\b|\(\s*select\b|--|/\*|;\s*\S""")
        private val whereKeyword = Regex("""(?i)\bwhere\b""")
        private val suffix = Regex("""(?i)\b(?:order\s+by|group\s+by|limit)\b|;""")
        private val exactUsername = Regex("""(?i)\busername\s*=""")
        private const val parentColumn = """(?<![.\w])(?:rconversation\.)?parentRef\b"""
        private val parentRef = Regex("""(?i)$parentColumn""")
        private val rootParent = Regex(
            """(?i)$parentColumn\s+is\s+null\b|\bifnull\(\s*$parentColumn\s*,\s*''\s*\)\s*={1,2}\s*''"""
        )

        private fun quote(ids: Collection<String>) = ids.joinToString(",") { "'${it.replace("'", "''")}'" }

        fun members(ids: List<String>): String {
            val cleaned = ids.filter { it.isNotBlank() && '\u0000' !in it }.distinct()
            return if (cleaned.isEmpty()) "0" else "rconversation.username IN (${quote(cleaned)})"
        }

        /** Resolve old aliases only after an explicit edit; keep unknown and ambiguous ids intact. */
        fun selectedMembers(saved: Set<String>, contacts: List<Pair<String, String>>): Set<String> {
            val exact = contacts.mapTo(hashSetOf()) { it.first }
            val aliases = contacts.filter { it.second.isNotBlank() && it.second in saved }
                .groupBy({ it.second }, { it.first })
            return saved.mapTo(linkedSetOf()) { old ->
                if (old in exact) old else aliases[old]?.distinct()?.singleOrNull() ?: old
            }
        }
    }
}
