package com.Johnny.wcx.features.items.contacts

import android.os.Build
import android.os.Environment
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.models.WeContact
import com.Johnny.wcx.features.items.secret_friend.SecretFriendState
import com.Johnny.wcx.utils.android.writeDownloadExport
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.OutputStream

internal object GroupManagementTools {
    private fun visible(id: String) = id !in HideContacts.hiddenContacts && !SecretFriendState.isStoredSecret(id)

    fun rooms(account: String, group: String?): Map<String, String> {
        check(WeDatabaseApi.currentAiAccount() == account)
        val rooms = if (group != null) {
            check(groupAutomationAllowed(account, group))
            mapOf(group to WeDatabaseApi.getDisplayName(group).ifBlank { "当前群" })
        } else {
            WeDatabaseApi.getGroups().filter { groupAutomationAllowed(account, it.wxId) }
                .associate { it.wxId to it.displayName.ifBlank { "未命名群聊" } }
        }
        check(WeDatabaseApi.currentAiAccount() == account)
        return rooms
    }

    fun checkConfiguration(account: String, group: String?): List<String> {
        val rooms = rooms(account, group)
        val issues = mutableMapOf<String, MutableList<String>>()
        var customCount = 0
        var enabledKeywordGroups = 0
        val paused = GroupManagementStore.pausedGroups(account)
        for ((id, title) in rooms) {
            fun issue(detail: String) { issues.getOrPut(detail) { mutableListOf() }.add(title) }
            val saved = GroupManagementStore.load(account, id)
            if (saved != null) customCount++
            if (id in paused) issue("批量暂停中，自动管理不会处理本群")
            val rules = saved ?: GroupManagementStore.effective(account, id)
            if ((rules.adEnabled || rules.checkIn) && !GroupChatManage.permitted(account, id)) issue("群聊管理未生效")
            if (rules.adEnabled) {
                if (rules.adTypes.isEmpty()) issue("广告识别未选择类型")
                if (GroupAdType.KEYWORD in rules.adTypes && groupRuleWords(rules.adWords).isEmpty()) issue("广告关键词为空")
                if (rules.adAction in setOf(GroupAdAction.REMOVE, GroupAdAction.WARN_THEN_REMOVE) &&
                    !KeywordKickMember.isManager(id, account)) issue("无法核实移出权限，广告清理不会移出成员")
            }
            if (rules.checkIn && groupRuleWords(rules.checkInWords).isEmpty()) issue("群签到未设置签到词")
            if (KeywordKickMember.groupEnabled(id)) {
                enabledKeywordGroups++
                if (!KeywordKickMember.configuredEnabled || !KeywordKickMember.isActive) issue("关键词踢人总开关未生效")
                if (!KeywordKickMember.hasUsableWords(account, id)) issue("没有有效的移出关键词（每项限 64 字）")
                if (!KeywordKickMember.isManager(id, account)) issue("无法核实关键词移出权限")
            }
            if (GroupMemberChangeNotify.enabledFor(account, id)) {
                if (GroupMemberChangeNotify.customFor(account, id) && !GroupMemberChangeNotify.configuredEnabled)
                    issue("进退群文案已单独设置，但通知总开关关闭")
                if (GroupMemberChangeNotify.configuredEnabled) {
                    if (!GroupMemberChangeNotify.hasDestination(account, id)) issue("进退群通知无可用的接收群")
                    if (GroupMemberChangeNotify.noticeTemplates(account, id).all(String::isBlank)) issue("所有进退群通知文案均为空")
                }
            }
        }
        check(WeApi.selfWxId == account)
        return buildList {
            add("已检查 ${rooms.size} 个群，其中 ${customCount} 个群单独配置了广告与签到。")
            if (rooms.isEmpty()) {
                add("暂无可检查的群，请等待微信加载完毕再试。")
                return@buildList
            }
            if (group == null && KeywordKickMember.configuredEnabled && enabledKeywordGroups == 0) {
                add("关键词踢人已开启，但没有可用的白名单群。")
            }
            issues.forEach { (problem, names) ->
                add("$problem\n" + names.take(3).joinToString("、") + if (names.size > 3) " 等 ${names.size} 个群" else "")
            }
            if (size == 1) add("未发现配置冲突。此检查不会发消息或修改群成员。")
        }
    }

    fun exemptChoices(account: String, group: String?): List<WeContact> {
        check(WeDatabaseApi.currentAiAccount() == account)
        val choices = if (group == null) WeDatabaseApi.getFriends() else {
            val roster = GroupManagementActions.roster(account, group)
            check(account in roster)
            WeDatabaseApi.getGroupMembers(group).filter { it.wxId in roster }
        }
        check(WeDatabaseApi.currentAiAccount() == account && (group == null || groupAutomationAllowed(account, group)))
        return choices.filter { it.wxId != account && visible(it.wxId) }
    }

    suspend fun exportMembers(account: String, group: String, includeIds: Boolean): String {
        val job = currentCoroutineContext()
        fun checkScope() {
            job.ensureActive()
            check(GroupChatManage.permitted(account, group) && WeDatabaseApi.currentAiAccount() == account &&
                KeywordKickMember.isManager(group, account))
        }
        checkScope()
        val before = GroupManagementActions.roster(account, group)
        check(account in before)
        val nicknames = WeDatabaseApi.getGroupMemberDisplayNames(group, account)
        val members = WeDatabaseApi.getGroupMembers(group).associateBy { it.wxId }
        val ids = before.filter { visible(it) }
        check(ids.isNotEmpty())
        val fileName = "wcx_group_${System.currentTimeMillis()}.csv"
        val write: (OutputStream) -> Unit = { output ->
            val writer = output.bufferedWriter(Charsets.UTF_8)
            writer.write("\uFEFF")
            writer.write(if (includeIds) "昵称,群昵称,微信ID,微信号,备注\r\n" else "昵称,群昵称\r\n")
            ids.forEach { id ->
                job.ensureActive()
                val member = members[id]
                val name = member?.nickname.orEmpty()
                val groupName = nicknames[id].orEmpty()
                writer.write(if (includeIds) groupCsvRow(name, groupName, id, member?.customWxId.orEmpty(),
                    member?.remarkName.orEmpty()) else groupCsvRow(name, groupName))
            }
            writer.flush()
            checkScope()
            check(before == GroupManagementActions.roster(account, group) && ids.all(::visible))
            job.ensureActive()
        }
        checkScope()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            writeDownloadExport(fileName, "text/csv", write)
        } else {
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "WCX")
            check(dir.isDirectory || dir.mkdirs())
            val temp = File.createTempFile(".group_", ".tmp", dir)
            try {
                temp.outputStream().use(write)
                checkScope()
                val dest = File(dir, fileName)
                check(!dest.exists() && temp.renameTo(dest))
            } finally {
                temp.delete()
            }
        }
        return "已导出 ${ids.size} 人至 Download/WCX/$fileName"
    }
}
