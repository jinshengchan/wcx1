package com.Johnny.wcx.features.items.contacts

import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.WeMessageApi
import com.Johnny.wcx.preferences.WePrefs
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object GroupCheckIn {
    private fun month() = SimpleDateFormat("yyyy-MM", Locale.ROOT).format(Date())

    private fun dataKey(account: String, group: String) = "group_manage_checkin:$account:$group"

    private fun counts(account: String, group: String, month: String): JSONObject {
        val data = JSONObject(WePrefs.getStringOrDef(dataKey(account, group), "{}"))
        return data.optJSONObject(month) ?: JSONObject()
    }

    fun matches(rules: GroupManagementRules, message: String): Boolean =
        rules.checkIn && message.trim() in groupRuleWords(rules.checkInWords)

    @Synchronized
    fun record(account: String, group: String, member: String, eventId: Long, message: String) {
        if (!GroupChatManage.mayProcess(account, group)) return
        val rules = GroupManagementStore.effective(account, group)
        if (!matches(rules, message)) return
        val month = month()
        val entries = counts(account, group, month)
        val memberEntry = entries.optJSONObject(member) ?: JSONObject()
        val recent = memberEntry.optJSONArray("recent")
        val ids = (0 until (recent?.length() ?: 0)).mapNotNull { recent?.optLong(it) }
        if (eventId in ids) return

        val count = memberEntry.optInt("count") + 1
        val updated = org.json.JSONArray((ids + eventId).takeLast(16))
        memberEntry.put("count", count).put("recent", updated)
        entries.put(member, memberEntry)
        WePrefs.putString(dataKey(account, group), JSONObject().put(month, entries).toString())

        if (rules.checkInReply.isBlank()) return
        val name = WeDatabaseApi.getGroupMemberDisplayName(group, member).ifBlank { member }
        val reply = rules.checkInReply.replace("%count%", count.toString()).replace("%name%", name)
        if (GroupChatManage.mayProcess(account, group) && GroupManagementStore.effective(account, group) == rules) {
            WeMessageApi.sendText(group, reply)
        }
    }

    fun ranking(account: String, group: String): String {
        val month = month()
        val entries = counts(account, group, month)
        val names = WeDatabaseApi.getGroupMemberDisplayNames(group, account)
        val ranking = entries.keys().asSequence().map { it to (entries.optJSONObject(it)?.optInt("count") ?: 0) }
            .sortedByDescending { it.second }.toList()
        if (ranking.isEmpty()) return "$month 暂无签到记录"
        return ranking.joinToString("\n", prefix = "$month 签到排行\n") { (member, count) ->
            "${names[member]?.ifBlank { member } ?: member}  $count 次"
        }
    }
}
