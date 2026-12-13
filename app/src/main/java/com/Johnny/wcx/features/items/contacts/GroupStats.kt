package com.Johnny.wcx.features.items.contacts

import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.models.MessageType

internal object GroupStats {
    private const val LIMIT = 50_000

    fun activity(account: String, group: String, days: Int): String {
        val end = System.currentTimeMillis() / 1000 + 1
        val messages = WeDatabaseApi.getMessagesBetween(group, end - days * 86_400L, end,
            limit = LIMIT, newestFirst = true, account = account)
        val names = WeDatabaseApi.getGroupMemberDisplayNames(group, account)
        val speakers = mutableMapOf<String, Int>()
        var joined = 0
        var left = 0
        for (message in messages) {
            if (message.type?.isSystem == true) {
                val event = GroupSystemMsgParser.parse(message.content) ?: continue
                when (event.kind) {
                    GroupSystemEventKind.JOIN -> joined += event.targets.size
                    GroupSystemEventKind.LEAVE, GroupSystemEventKind.KICK -> left += event.targets.size
                }
            } else {
                val sender = if (message.isSend != 0) account else groupSender(message.content)?.first ?: continue
                speakers[sender] = (speakers[sender] ?: 0) + 1
            }
        }
        return buildString {
            appendLine("近 $days 天 · ${messages.size} 条消息 · ${speakers.size} 位活跃成员")
            appendLine("入群 $joined 人次 · 退群或被移出 $left 人次")
            if (messages.size == LIMIT) appendLine("结果包含最近 $LIMIT 条消息")
            if (speakers.isNotEmpty()) appendLine("发言排行")
            speakers.entries.sortedByDescending { it.value }.take(10).forEachIndexed { index, (sender, count) ->
                val name = if (sender == account) "我" else names[sender]?.ifBlank { sender } ?: sender
                appendLine("${index + 1}. $name  $count 条")
            }
        }.trimEnd()
    }

    fun inviteTop(account: String, group: String, days: Int) = invites(account, group, days, topOnly = true)

    fun invites(account: String, group: String, days: Int, topOnly: Boolean = false): String {
        val end = System.currentTimeMillis() / 1000 + 1
        val system = WeDatabaseApi.getMessagesBetween(group, end - days * 86_400L, end,
            typeCodes = setOf(MessageType.SYSTEM.code), limit = LIMIT, newestFirst = true, account = account)
        val invites = mutableMapOf<String, MutableList<String>>()
        val seen = mutableSetOf<Long>()
        for (message in system) {
            if (message.msgSvrId > 0 && !seen.add(message.msgSvrId)) continue
            val event = GroupSystemMsgParser.parse(message.content) ?: continue
            if (event.kind != GroupSystemEventKind.JOIN) continue
            val inviter = event.operator ?: continue
            if (event.raw.startsWith("你通过") || event.raw.startsWith("you joined", true)) continue
            invites.getOrPut(inviter) { mutableListOf() }.addAll(event.targets)
        }
        if (invites.isEmpty()) return "近 $days 天未找到含邀请人的入群消息"
        if (topOnly) {
            val best = invites.values.maxOf { it.size }
            val leaders = invites.filterValues { it.size == best }.keys
            val note = if (system.size == LIMIT) "（仅统计最近 $LIMIT 条系统消息）" else ""
            return "${leaders.joinToString("、")} · $best 人次$note"
        }
        return buildString {
            appendLine("近 $days 天邀请排行 · 来自本机保存的群系统消息")
            if (system.size == LIMIT) appendLine("结果包含最近 $LIMIT 条群系统消息")
            invites.entries.sortedByDescending { it.value.size }.forEachIndexed { index, (inviter, targets) ->
                appendLine("${index + 1}. $inviter  ${targets.size} 人次")
                appendLine(targets.take(20).joinToString("、") + if (targets.size > 20) " 等" else "")
            }
        }.trimEnd()
    }
}
