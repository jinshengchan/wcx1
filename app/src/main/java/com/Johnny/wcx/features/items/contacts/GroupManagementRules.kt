package com.Johnny.wcx.features.items.contacts

import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.collections.LruCache
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class GroupManagementRules(
    val checkIn: Boolean = false,
    val checkInWords: String = "签到",
    val checkInReply: String = "签到成功，本月第 %count% 次",
    val adEnabled: Boolean = false,
    val adTypes: Set<GroupAdType> = setOf(
        GroupAdType.LINK, GroupAdType.ARTICLE, GroupAdType.MINI_PROGRAM, GroupAdType.CARD, GroupAdType.FILE,
    ),
    val adAction: GroupAdAction = GroupAdAction.WARN,
    val warnings: Int = 3,
    val adWords: String = "",
    val allowWords: String = "",
    val rememberOffenders: Boolean = false,
    val exemptMembers: Set<String> = emptySet(),
    val warningResetHours: Int = 72,
    val longMessageLimit: Int = 800,
    val burstCount: Int = 6,
    val burstSeconds: Int = 10,
    val warningTemplate: String = "%name%，请遵守群规：%kind%%progress%",
)

internal enum class GroupAdAction(val title: String) {
    WARN("仅提醒"),
    WARN_THEN_BLOCK("警告后本地屏蔽"),
    WARN_THEN_REMOVE("警告后移出群聊"),
    BLOCK("直接本地屏蔽"),
    REMOVE("直接移出群聊"),
}

internal enum class GroupAdType(val title: String) {
    LINK("网页链接"), ARTICLE("公众号文章"), MINI_PROGRAM("小程序"), CARD("名片"), FILE("文件"),
    IMAGE("图片"), PHONE("手机号"), WECHAT_ID("微信号"), KEYWORD("自定义关键词"),
    LONG_MESSAGE("超长消息"), FLOOD("连续刷屏"),
}

internal object GroupManagementStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val defaults = GroupManagementRules()
    private val cachedRules = LruCache<String, GroupManagementRules>(16, 0.75f, 128)

    private fun pausedKey(account: String) = "group_manage_paused:$account"

    fun pausedGroups(account: String): Set<String> =
        WePrefs.getStringSetOrDef(pausedKey(account), emptySet())

    fun activeFor(account: String, group: String) =
        groupAutomationAllowed(account, group) && group !in pausedGroups(account)

    /** Mutate just the reviewed groups. Hidden and currently unavailable groups retain their state. */
    @Synchronized
    fun updatePaused(account: String, pause: Set<String>, resume: Set<String>) {
        require(pause.intersect(resume).isEmpty() && (pause + resume).all { groupAutomationAllowed(account, it) })
        val updated = (pausedGroups(account) - resume) + pause
        WePrefs.putStringSet(pausedKey(account), updated)
    }

    private fun key(account: String, group: String?) = "group_manage_rules:$account:${group.orEmpty()}"

    fun load(account: String, group: String?): GroupManagementRules? =
        WePrefs.getString(key(account, group))?.let { value ->
            cachedRules[value] ?: runCatching { json.decodeFromString<GroupManagementRules>(value) }
                .getOrNull()?.also { cachedRules[value] = it }
        }

    fun effective(account: String, group: String): GroupManagementRules =
        load(account, group) ?: load(account, null) ?: defaults

    fun save(account: String, group: String?, rules: GroupManagementRules?) {
        val key = key(account, group)
        if (rules == null) WePrefs.remove(key) else WePrefs.putString(key, json.encodeToString(rules))
    }
}

internal fun groupRuleWords(raw: String): List<String> =
    raw.split(',', '，', ';', '；', '\n').map(String::trim).filter(String::isNotEmpty).distinct()

internal fun groupSender(content: String): Pair<String, String>? {
    val separator = content.indexOf(":\n")
    if (separator !in 1..128) return null
    val sender = content.substring(0, separator)
    if (sender.any { !it.isLetterOrDigit() && it !in "_-@." }) return null
    return sender to content.substring(separator + 2)
}
