package com.Johnny.wcx.features.items.contacts

import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.WeMessageApi
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.collections.LruCache

internal object GroupAdKick {
    private val phone = Regex("(?<!\\d)1[3-9]\\d{9}(?!\\d)")
    private val wxId = Regex("(?i)(?:wxid_[a-z0-9_]{6,}|(?:微信|vx|weixin)\\s*[:：]?\\s*[a-z][a-z0-9_-]{4,19})")
    private val url = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
    private val articleUrl = Regex("https?://mp\\.weixin\\.qq\\.com/.*", RegexOption.IGNORE_CASE)
    private val appType = Regex("<appmsg\\b[^>]*>.*?<type>(\\d+)</type>", RegexOption.DOT_MATCHES_ALL)
    private val flood = LruCache<String, ArrayDeque<Long>>(32, 0.75f, 512)
    private val quotas = LruCache<String, ArrayDeque<Long>>(16, 0.75f, 128)
    private val warnings = LruCache<String, Pair<Long, Int>>(32, 0.75f, 512)
    private val pending = mutableSetOf<String>()

    private fun blockKey(account: String, group: String) = "group_manage_ad_block:$account:$group"
    private fun offenderKey(account: String, group: String) = "group_manage_ad_offenders:$account:$group"

    fun isBlocked(account: String, group: String, sender: String): Boolean =
        sender in WePrefs.getStringSetOrDef(blockKey(account, group), emptySet())

    @Synchronized
    fun clearLists(account: String, group: String) {
        WePrefs.remove(blockKey(account, group))
        WePrefs.remove(offenderKey(account, group))
    }

    @Synchronized
    fun match(
        account: String,
        group: String,
        sender: String,
        type: Int,
        body: String,
        rules: GroupManagementRules,
    ): String? {
        if (!rules.adEnabled || sender in rules.exemptMembers || groupRuleWords(rules.allowWords).any { body.contains(it, ignoreCase = true) }) return null
        val groupKey = "$account|$group"
        val memberKey = "$groupKey|$sender"
        val now = System.currentTimeMillis()
        val matched = if (rules.rememberOffenders && sender in WePrefs.getStringSetOrDef(offenderKey(account, group), emptySet())) {
            "广告黑名单"
        } else {
            detect(type, body, rules)?.title ?: if (GroupAdType.FLOOD in rules.adTypes &&
                hitsLimit(flood, memberKey, now, rules.burstSeconds.coerceIn(1, 600) * 1000L,
                    rules.burstCount.coerceIn(2, 50), resetOnHit = true)
            ) GroupAdType.FLOOD.title else null
        } ?: return null
        if (!hitsLimit(quotas, groupKey, now, 60_000L, 5)) return matched
        return null
    }

    private fun detect(type: Int, body: String, rules: GroupManagementRules): GroupAdType? {
        val category = when {
            type == 3 -> GroupAdType.IMAGE
            type == 42 -> GroupAdType.CARD
            type and 0xffff == 49 -> when (appType.find(body)?.groupValues?.get(1)?.toIntOrNull()) {
                5 -> if (url.findAll(body).any { articleUrl.matches(it.value) }) GroupAdType.ARTICLE else GroupAdType.LINK
                33, 36 -> GroupAdType.MINI_PROGRAM
                42 -> GroupAdType.CARD
                6, 74 -> GroupAdType.FILE
                else -> null
            }
            else -> null
        }
        if (category != null && category in rules.adTypes) return category
        if (type != GroupSystemMsgParser.GROUP_TEXT_MSG_TYPE) return null
        return rules.adTypes.firstOrNull { adType ->
            when (adType) {
                GroupAdType.LINK -> url.findAll(body).any { !articleUrl.matches(it.value) }
                GroupAdType.ARTICLE -> url.findAll(body).any { articleUrl.matches(it.value) }
                GroupAdType.PHONE -> phone.containsMatchIn(body)
                GroupAdType.WECHAT_ID -> wxId.containsMatchIn(body)
                GroupAdType.KEYWORD -> groupRuleWords(rules.adWords).any { body.contains(it, ignoreCase = true) }
                GroupAdType.LONG_MESSAGE -> body.length > rules.longMessageLimit.coerceIn(1, 20_000)
                else -> false
            }
        }
    }

    private fun hitsLimit(
        cache: LruCache<String, ArrayDeque<Long>>,
        key: String,
        now: Long,
        window: Long,
        limit: Int,
        resetOnHit: Boolean = false,
    ): Boolean {
        val times = cache[key] ?: ArrayDeque<Long>().also { cache[key] = it }
        while (times.isNotEmpty() && now - times.first() >= window) times.removeFirst()
        if (!resetOnHit && times.size >= limit) return true
        times.addLast(now)
        if (!resetOnHit || times.size < limit) return false
        times.clear()
        return true
    }

    suspend fun handle(account: String, group: String, sender: String, kind: String, rules: GroupManagementRules) {
        fun allowed() = GroupChatManage.mayProcess(account, group) && GroupManagementStore.effective(account, group) == rules
        if (!allowed() || sender == account || sender in rules.exemptMembers) return
        val key = "$account|$group|$sender"
        if (!synchronized(this) { pending.add(key) }) return
        try {
            val block = rules.adAction == GroupAdAction.BLOCK || rules.adAction == GroupAdAction.WARN_THEN_BLOCK
            val remove = rules.adAction == GroupAdAction.REMOVE || rules.adAction == GroupAdAction.WARN_THEN_REMOVE
            val count = bumpWarning(key, rules.warningResetHours)
            val limit = rules.warnings.coerceIn(1, 20)
            val waitForWarnings = rules.adAction == GroupAdAction.WARN_THEN_BLOCK || rules.adAction == GroupAdAction.WARN_THEN_REMOVE
            val name = WeDatabaseApi.getGroupMemberDisplayName(group, sender).ifBlank { sender }
            if (!allowed()) return
            if (rules.adAction == GroupAdAction.WARN || (waitForWarnings && count < limit)) {
                val progress = if (waitForWarnings) "（$count/$limit）" else ""
                val warning = rules.warningTemplate.replace("%progress%", progress).replace("%kind%", kind)
                    .replace("%count%", count.toString()).replace("%limit%", limit.toString()).replace("%name%", name)
                val sent = warning.isNotBlank() && allowed() && WeMessageApi.sendText(group, warning)
                GroupManagementHistory.append(account, group, sender, "$kind · 提醒",
                    if (sent) "已提交提醒$progress" else "未提交提醒")
                return
            }

            val outcome = when {
                block -> {
                    addMember(blockKey(account, group), sender)
                    true to "已在本机屏蔽后续消息"
                }
                remove -> {
                    val result = GroupManagementActions.remove(account, group, sender, ::allowed) {
                        KeywordKickMember.mayRemoveOrdinaryMember(group, account, sender)
                    }
                    (result == GroupRemovalResult.ABSENT) to result.description
                }
                else -> return
            }
            GroupManagementHistory.append(account, group, sender, "$kind · ${rules.adAction.title}", outcome.second)
            if (!allowed()) return
            if (outcome.first) {
                if (rules.rememberOffenders) addMember(offenderKey(account, group), sender)
                synchronized(this) { warnings.remove(key) }
            }
            if (outcome.first && allowed()) WeMessageApi.sendText(group, "$name：$kind，${outcome.second}")
        } finally {
            synchronized(this) { pending.remove(key) }
        }
    }

    @Synchronized
    private fun addMember(key: String, sender: String) {
        WePrefs.putStringSet(key, WePrefs.getStringSetOrDef(key, emptySet()) + sender)
    }

    @Synchronized
    private fun bumpWarning(key: String, resetHours: Int): Int {
        val now = System.currentTimeMillis()
        val previous = warnings[key]
        val count = if (previous != null && now - previous.first in 0 until (resetHours.coerceIn(1, 720) * 3_600_000L)) previous.second + 1 else 1
        warnings[key] = now to count
        return count
    }
}
