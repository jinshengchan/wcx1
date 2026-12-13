package com.Johnny.wcx.features.items.contacts

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.tencent.mm.chatroom.ui.ChatroomInfoUI
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.WeDatabaseListenerApi
import com.Johnny.wcx.features.api.core.models.WeGroup
import com.Johnny.wcx.features.api.ui.WeContactPrefsScreenApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.SingleContactSelector
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.collections.LruCache
import com.Johnny.wcx.utils.strings.isGroupChatWxId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Feature(name = "群聊管理", categories = ["联系人与群组"], description = "在群聊信息页集中设置群规则并查看统计")
object GroupChatManage : ClickableFeature(), WeContactPrefsScreenApi.IContactInfoProvider,
    WeDatabaseListenerApi.IInsertListener, WeDatabaseListenerApi.IInsertFilter {

    override val defaultEnabled = true
    private const val ENTRY = "wcx_group_chat_manage"
    private const val TAG = "GroupChatManage"
    private val handled = LruCache<String, Boolean>(32, 0.75f, 1024)
    @Volatile private var scope: CoroutineScope? = null

    override fun onEnable() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        WeContactPrefsScreenApi.addProvider(this)
        WeDatabaseListenerApi.addListener(this)
    }

    override fun onDisable() {
        scope?.cancel()
        scope = null
        WeContactPrefsScreenApi.removeProvider(this)
        WeDatabaseListenerApi.removeListener(this)
        synchronized(handled) { handled.clear() }
    }

    internal fun permitted(account: String, group: String) =
        isActive && configuredEnabled && groupAutomationAllowed(account, group)

    internal fun mayProcess(account: String, group: String) =
        isActive && configuredEnabled && GroupManagementStore.activeFor(account, group)

    private fun groupOf(activity: Activity): String? {
        if (!ChatroomInfoUI::class.java.isInstance(activity)) return null
        val intent = activity.intent ?: return null
        val account = WeApi.selfWxId
        return sequenceOf("RoomInfo_Id", "Chat_User", "room_name", "Contact_ChatRoomId", "Contact_User")
            .mapNotNull(intent::getStringExtra)
            .firstOrNull { it.isGroupChatWxId && permitted(account, it) }
    }

    override fun getContactInfoItem(activity: Activity): List<WeContactPrefsScreenApi.PreferenceItem> {
        groupOf(activity) ?: return emptyList()
        return listOf(WeContactPrefsScreenApi.PreferenceItem(
            key = ENTRY, title = "群聊管理", position = WeContactPrefsScreenApi.POSITION_TOP_OF_INJECTED,
        ))
    }

    override fun onItemClick(activity: Activity, key: String): Boolean {
        if (key != ENTRY) return false
        val group = groupOf(activity) ?: return false
        show(activity, group)
        return true
    }

    override fun onClick(context: ComponentActivity) = show(context, null)

    override fun allowInsert(table: String, values: ContentValues): Boolean {
        if (table != "message" || values.getAsInteger("isSend") != 0) return true
        if (GroupSystemMsgParser.isSystemMessage(values.getAsInteger("type") ?: return true)) return true
        val group = values.getAsString("talker") ?: return true
        val account = WeApi.selfWxId
        if (!group.isGroupChatWxId || !mayProcess(account, group)) return true
        val rules = GroupManagementStore.effective(account, group)
        if (!rules.adEnabled) return true
        val sender = groupSender(values.getAsString("content").orEmpty())?.first ?: return true
        return sender == account || sender in rules.exemptMembers || !GroupAdKick.isBlocked(account, group, sender)
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (table != "message" || values.getAsInteger("isSend") != 0) return
        val currentScope = scope ?: return
        val group = values.getAsString("talker")?.takeIf { it.isGroupChatWxId } ?: return
        val account = WeApi.selfWxId
        if (!freshGroupMessage(values) || !mayProcess(account, group)) return
        val rules = GroupManagementStore.effective(account, group)
        if (!rules.checkIn && !rules.adEnabled) return
        val type = values.getAsInteger("type") ?: return
        if (GroupSystemMsgParser.isSystemMessage(type)) return
        val (sender, body) = groupSender(values.getAsString("content").orEmpty()) ?: return
        if (sender == account || (rules.adEnabled && sender !in rules.exemptMembers && GroupAdKick.isBlocked(account, group, sender))) return
        val serverId = values.getAsLong("msgSvrId")?.takeIf { it > 0 } ?: return
        synchronized(handled) {
            val key = "$account|$group|$serverId"
            if (handled.containsKey(key)) return
            handled[key] = true
        }

        val checkIn = type == GroupSystemMsgParser.GROUP_TEXT_MSG_TYPE && GroupCheckIn.matches(rules, body)
        val ad = GroupAdKick.match(account, group, sender, type, body, rules)
        if (!checkIn && ad == null) return
        currentScope.launch {
            try {
                if (ad != null) GroupAdKick.handle(account, group, sender, ad, rules)
                else GroupCheckIn.record(account, group, sender, serverId, body)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                WeLogger.e(TAG, "群规则处理失败", e)
            }
        }
    }

    private fun show(host: Context, initialGroup: String?) {
        val account = WeApi.selfWxId.takeIf(String::isNotBlank) ?: return
        showComposeDialog(host) {
            var group by remember { mutableStateOf(initialGroup) }
            var page by remember { mutableStateOf("menu") }
            val target = group
            val back = { page = "menu" }
            when (page) {
                "pick" -> {
                    var groups by remember { mutableStateOf(emptyList<WeGroup>()) }
                    LaunchedEffect(Unit) {
                        groups = withContext(Dispatchers.IO) {
                            runCatching { WeDatabaseApi.getGroups().filter { groupAutomationAllowed(account, it.wxId) } }
                                .getOrDefault(emptyList())
                        }
                    }
                    SingleContactSelector(title = "选择群聊", contacts = groups, initialSelectedWxId = null, onDismiss = back,
                        onConfirm = { group = it; back() })
                }
                "pause" -> ManagementPausePage(account, back)
                "check" -> ManagementCheckPage(account, target, back)
                "history" -> ManagementHistoryPage(account, target, back)
                "export" -> if (target != null) MemberExportPage(account, target, back)
                "tops" -> InviteOverviewPage(account, back)
                "rules" -> RulesEditor(account, target, back)
                "keyword" -> if (target != null) KeywordEditor(account, target, back)
                "notice" -> if (target != null) NoticeEditor(account, target, back)
                "activity", "invite", "checkin" -> if (target != null) StatsPage(account, target, page, back)
                else -> AlertDialogContent(
                    title = { Text("群聊管理") },
                    text = {
                        DefaultColumn(scrollable = true) {
                            if (target == null) {
                                ManagementRow("全局广告与签到规则", "应用于采用全局规则的群聊") { page = "rules" }
                                ManagementRow("选择群聊", "单独配置、统计或导出成员") { page = "pick" }
                                ManagementRow("批量暂停与恢复", "只调整所选群，不改原规则") { page = "pause" }
                                ManagementRow("配置体检", "检查开关、规则与群权限") { page = "check" }
                                ManagementRow("查看处理记录", "仅限当前账号 · 最近 300 条") { page = "history" }
                                ManagementRow("各群邀请榜首") { page = "tops" }
                                if (host is ComponentActivity) {
                                    ManagementRow("进退群提醒设置") { onDismiss(); GroupMemberChangeNotify.onClick(host) }
                                    ManagementRow("入群欢迎语设置") { onDismiss(); GroupWelcomeMessage.onClick(host) }
                                    ManagementRow("关键词踢人设置") { onDismiss(); KeywordKickMember.onClick(host) }
                                }
                            } else {
                                var name by remember(target) { mutableStateOf(target) }
                                LaunchedEffect(target) {
                                    name = withContext(Dispatchers.IO) {
                                        runCatching { WeDatabaseApi.getDisplayName(target) }.getOrNull()?.ifBlank { target } ?: target
                                    }
                                }
                                Text(name)
                                if (target in GroupManagementStore.pausedGroups(account)) {
                                    ManagementRow("本群自动管理已暂停", "点此调整暂停名单") { page = "pause" }
                                }
                                ManagementRow("本群广告与签到规则") { page = "rules" }
                                ManagementRow("本群进退群提醒") { page = "notice" }
                                ManagementRow("本群关键词踢人") { page = "keyword" }
                                ManagementRow("本群配置体检") { page = "check" }
                                ManagementRow("本群处理记录") { page = "history" }
                                ManagementRow("导出本群成员", "CSV · 仅群主或管理员可用") { page = "export" }
                                ManagementRow("本月签到统计") { page = "checkin" }
                                ManagementRow("群活跃统计") { page = "activity" }
                                ManagementRow("群邀请排行") { page = "invite" }
                                ManagementRow("全局配置") { group = null }
                            }
                        }
                    },
                    confirmButton = { Button(onClick = onDismiss) { Text("关闭") } },
                )
            }
        }
    }

    @Composable
    private fun RulesEditor(account: String, group: String?, back: () -> Unit) {
        val saved = remember(account, group) { GroupManagementStore.load(account, group) }
        var custom by remember { mutableStateOf(group == null || saved != null) }
        var rules by remember {
            mutableStateOf(saved ?: GroupManagementStore.load(account, null) ?: GroupManagementRules())
        }
        var warningText by remember { mutableStateOf(rules.warnings.toString()) }
        var resetText by remember { mutableStateOf(rules.warningResetHours.toString()) }
        var lengthText by remember { mutableStateOf(rules.longMessageLimit.toString()) }
        var burstText by remember { mutableStateOf(rules.burstCount.toString()) }
        var secondsText by remember { mutableStateOf(rules.burstSeconds.toString()) }
        var pickingExempt by remember { mutableStateOf(false) }
        if (pickingExempt) {
            AdExemptSelector(account, group, rules.exemptMembers, { pickingExempt = false }) {
                rules = rules.copy(exemptMembers = it)
            }
            return
        }
        AlertDialogContent(
            title = { Text(if (group == null) "全局群规则" else "本群规则") },
            text = {
                DefaultColumn(scrollable = true) {
                    if (group != null) ManagementSwitch("单独配置本群", custom) { custom = it }
                    else Text("适用于采用全局规则的全部群聊")
                    if (custom) {
                        ManagementSwitch("群签到", rules.checkIn) { rules = rules.copy(checkIn = it) }
                        if (rules.checkIn) {
                            ManagementField("签到词（逗号分隔）", rules.checkInWords) { rules = rules.copy(checkInWords = it) }
                            ManagementField("签到回复（%name%、%count%）", rules.checkInReply) { rules = rules.copy(checkInReply = it) }
                            Text("回复留空时只记录次数")
                        }
                        ManagementSwitch("群广告清理", rules.adEnabled) { rules = rules.copy(adEnabled = it) }
                        if (rules.adEnabled) {
                            GroupAdType.entries.forEach { type ->
                                ManagementSwitch(type.title, type in rules.adTypes) { enabled ->
                                    rules = rules.copy(adTypes = if (enabled) rules.adTypes + type else rules.adTypes - type)
                                }
                            }
                            if (GroupAdType.LONG_MESSAGE in rules.adTypes) {
                                ManagementField("超长消息阈值（1–20000 字）", lengthText) {
                                    lengthText = it.filter(Char::isDigit).take(5)
                                }
                            }
                            if (GroupAdType.FLOOD in rules.adTypes) {
                                ManagementField("刷屏时间窗口（1–600 秒）", secondsText) {
                                    secondsText = it.filter(Char::isDigit).take(3)
                                }
                                ManagementField("窗口内消息数（2–50）", burstText) {
                                    burstText = it.filter(Char::isDigit).take(2)
                                }
                            }
                            GroupAdAction.entries.forEach { action ->
                                ManagementRow(action.title, if (rules.adAction == action) "已选" else null) {
                                    rules = rules.copy(adAction = action)
                                }
                            }
                            if (rules.adAction == GroupAdAction.WARN_THEN_BLOCK || rules.adAction == GroupAdAction.WARN_THEN_REMOVE) {
                                ManagementField("处置所需警告次数（1–20）", warningText) {
                                    warningText = it.filter(Char::isDigit).take(2)
                                }
                                ManagementField("警告重置间隔（1–720 小时）", resetText) {
                                    resetText = it.filter(Char::isDigit).take(3)
                                }
                                Text("警告次数仅在本次微信运行期间累计。")
                            }
                            if (rules.adAction != GroupAdAction.REMOVE && rules.adAction != GroupAdAction.BLOCK) {
                                ManagementField("警告文案", rules.warningTemplate) { rules = rules.copy(warningTemplate = it.take(500)) }
                                Text("%name% 昵称 · %kind% 类型 · %progress% 进度 · %count% 次数 · %limit% 上限")
                            }
                            ManagementRow("豁免成员 · ${rules.exemptMembers.size} 人", "不受广告清理和已有广告屏蔽影响") {
                                pickingExempt = true
                            }
                            ManagementField("广告关键词（逗号分隔）", rules.adWords) { rules = rules.copy(adWords = it) }
                            ManagementField("放行词（逗号分隔）", rules.allowWords) { rules = rules.copy(allowWords = it) }
                            ManagementSwitch("处置成功后加入本群广告黑名单", rules.rememberOffenders) { rules = rules.copy(rememberOffenders = it) }
                        }
                    }
                    if (group != null) {
                        var confirmClear by remember { mutableStateOf(false) }
                        ManagementRow(if (confirmClear) "确认清除本群广告黑名单及本地屏蔽" else "清除本群广告黑名单及本地屏蔽") {
                            if (confirmClear && groupAutomationAllowed(account, group)) GroupAdKick.clearLists(account, group)
                            confirmClear = !confirmClear
                        }
                    }
                }
            },
            confirmButton = { Button(onClick = {
                if (WeApi.selfWxId == account && (group == null || groupAutomationAllowed(account, group))) {
                    val updated = rules.copy(
                        warnings = warningText.toIntOrNull()?.coerceIn(1, 20) ?: rules.warnings,
                        warningResetHours = resetText.toIntOrNull()?.coerceIn(1, 720) ?: rules.warningResetHours,
                        longMessageLimit = lengthText.toIntOrNull()?.coerceIn(1, 20_000) ?: rules.longMessageLimit,
                        burstSeconds = secondsText.toIntOrNull()?.coerceIn(1, 600) ?: rules.burstSeconds,
                        burstCount = burstText.toIntOrNull()?.coerceIn(2, 50) ?: rules.burstCount,
                        warningTemplate = rules.warningTemplate.ifBlank { GroupManagementRules().warningTemplate },
                    )
                    GroupManagementStore.save(account, group, updated.takeIf { custom })
                }
                back()
            }) { Text("保存") } },
            dismissButton = { TextButton(onClick = back) { Text("返回") } },
        )
    }

    @Composable
    private fun KeywordEditor(account: String, group: String, back: () -> Unit) {
        var enabled by remember { mutableStateOf(KeywordKickMember.groupEnabled(group)) }
        val savedWords = remember { KeywordKickMember.groupWords(account, group) }
        var custom by remember { mutableStateOf(savedWords != null) }
        var words by remember { mutableStateOf(savedWords ?: KeywordKickMember.globalWords()) }
        AlertDialogContent(
            title = { Text("本群关键词踢人") },
            text = { DefaultColumn(scrollable = true) {
                Text(if (KeywordKickMember.configuredEnabled) "关键词踢人总开关已开启" else "请在关键词踢人设置开启总开关")
                ManagementSwitch("在本群生效", enabled) { enabled = it }
                ManagementSwitch("使用本群关键词", custom) { custom = it }
                if (custom) ManagementField("关键词（逗号分隔）", words) { words = it }
            } },
            confirmButton = { Button(onClick = {
                if (groupAutomationAllowed(account, group)) KeywordKickMember.saveGroup(account, group, enabled, words.takeIf { custom })
                back()
            }) { Text("保存") } },
            dismissButton = { TextButton(onClick = back) { Text("返回") } },
        )
    }

    @Composable
    private fun NoticeEditor(account: String, group: String, back: () -> Unit) {
        var enabled by remember { mutableStateOf(GroupMemberChangeNotify.enabledFor(account, group)) }
        var custom by remember { mutableStateOf(GroupMemberChangeNotify.customFor(account, group)) }
        val templates = remember { GroupMemberChangeNotify.noticeTemplates(account, group) }
        var join by remember { mutableStateOf(templates[0]) }
        var leave by remember { mutableStateOf(templates[1]) }
        var kick by remember { mutableStateOf(templates[2]) }
        var delay by remember { mutableStateOf(GroupMemberChangeNotify.delayMillisFor(account, group).toString()) }
        AlertDialogContent(
            title = { Text("本群进退群提醒") },
            text = { DefaultColumn(scrollable = true) {
                Text(if (GroupMemberChangeNotify.configuredEnabled) "群成员变动通知总开关已开启" else "请在群成员变动通知设置开启总开关")
                ManagementSwitch("在本群生效", enabled) { enabled = it }
                ManagementSwitch("使用本群提醒文案", custom) { custom = it }
                if (custom) {
                    ManagementField("入群提醒", join) { join = it }
                    ManagementField("退群提醒", leave) { leave = it }
                    ManagementField("被移出提醒", kick) { kick = it }
                    ManagementField("提醒延迟（0–10000 毫秒）", delay) { delay = it.filter(Char::isDigit).take(5) }
                    Text("1000 毫秒 = 1 秒；某类文案留空即关闭该类提醒。")
                    Text("{nickname} 成员 · {group} 群名 · {operator} 邀请人或操作者")
                }
            } },
            confirmButton = { Button(onClick = {
                if (groupAutomationAllowed(account, group)) {
                    GroupMemberChangeNotify.setGroupEnabled(account, group, enabled)
                    GroupMemberChangeNotify.setGroupTemplates(account, group, listOf(join, leave, kick).takeIf { custom },
                        delay.toIntOrNull()?.coerceIn(0, 10_000) ?: 0)
                }
                back()
            }) { Text("保存") } },
            dismissButton = { TextButton(onClick = back) { Text("返回") } },
        )
    }

    @Composable
    private fun StatsPage(account: String, group: String, page: String, back: () -> Unit) {
        var days by remember { mutableStateOf(7) }
        var result by remember { mutableStateOf("") }
        LaunchedEffect(days, page) {
            result = "统计中…"
            result = withContext(Dispatchers.IO) {
                runCatching {
                    if (!permitted(account, group)) return@runCatching "群聊不可用"
                    val stats = when (page) {
                        "activity" -> GroupStats.activity(account, group, days)
                        "invite" -> GroupStats.invites(account, group, days)
                        else -> GroupCheckIn.ranking(account, group)
                    }
                    if (permitted(account, group)) stats else "群聊不可用"
                }.getOrElse { "统计失败" }
            }
        }
        AlertDialogContent(
            title = { Text(when (page) {
                "activity" -> "群活跃统计"
                "invite" -> "群邀请排行"
                else -> "群签到统计"
            }) },
            text = { DefaultColumn(scrollable = true) {
                if (page != "checkin") listOf(7, 30, 90).forEach { range ->
                    ManagementRow("近 $range 天", if (range == days) "已选" else null) { days = range }
                }
                Text(result)
            } },
            confirmButton = { Button(onClick = back) { Text("返回") } },
        )
    }
}

@Composable
internal fun ManagementRow(label: String, summary: String? = null, onClick: () -> Unit) {
    ListItem(modifier = Modifier.clickable(onClick = onClick), headlineContent = { Text(label) },
        supportingContent = if (summary == null) null else { { Text(summary) } })
}

@Composable
internal fun ManagementSwitch(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    ListItem(modifier = Modifier.clickable { onToggle(!checked) }, headlineContent = { Text(label) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) })
}

@Composable
private fun ManagementField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
}
