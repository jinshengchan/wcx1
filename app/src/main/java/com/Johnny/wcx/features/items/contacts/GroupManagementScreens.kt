package com.Johnny.wcx.features.items.contacts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.models.WeContact
import com.Johnny.wcx.features.api.core.models.WeGroup
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.ContactsSelector
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun ManagementCheckPage(account: String, group: String?, back: () -> Unit) {
    var result by remember { mutableStateOf(listOf("检查中…")) }
    var reload by remember { mutableStateOf(0) }
    LaunchedEffect(account, group, reload) {
        result = listOf("检查中…")
        result = withContext(Dispatchers.IO) {
            runCatching { GroupManagementTools.checkConfiguration(account, group) }
                .getOrElse { listOf("群聊或账号暂不可用，请稍后重试。") }
        }
    }
    AlertDialogContent(
        title = { Text("配置体检") },
        text = { DefaultColumn(scrollable = true) {
            result.forEachIndexed { index, item ->
                if (index == 0) Text(item, color = MaterialTheme.colorScheme.primary)
                else Text(item)
            }
        } },
        confirmButton = { Button(onClick = { reload++ }) { Text("重新检查") } },
        dismissButton = { TextButton(onClick = back) { Text("返回") } },
    )
}

@Composable
internal fun ManagementHistoryPage(account: String, group: String?, back: () -> Unit) {
    var rooms by remember { mutableStateOf(emptyMap<String, String>()) }
    var entries by remember { mutableStateOf(emptyList<GroupManagementHistory.Entry>()) }
    var message by remember { mutableStateOf("读取中…") }
    var confirming by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var clearing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val time = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
    LaunchedEffect(account, group, reload) {
        confirming = false
        entries = emptyList()
        message = "读取中…"
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val names = historyRoomNames(account, group)
                val records = GroupManagementHistory.recent(account, names.keys)
                check(WeApi.selfWxId == account)
                names to records
            }.getOrNull()
        }
        if (result == null) {
            message = "无法读取记录，请确认账号和群聊状态。"
        } else {
            rooms = result.first
            entries = result.second
            message = if (entries.isEmpty()) "暂无处理记录" else "共 ${entries.size} 条 · 当前账号最近 300 条，仅保存在本机"
        }
    }
    AlertDialogContent(
        title = { Text(if (group == null) "群管理处理记录" else "本群处理记录") },
        text = {
            if (confirming) {
                Text(if (group == null) "清除当前账号可见群聊的处理记录？不会清除规则和黑名单。"
                    else "清除本群处理记录？不会影响其他群或黑名单。")
            } else {
                LazyColumn(Modifier.fillMaxWidth()) {
                    item { Text(message, color = MaterialTheme.colorScheme.primary) }
                    items(entries) { entry ->
                        Column(Modifier.padding(vertical = 8.dp)) {
                            Text(entry.action, style = MaterialTheme.typography.titleSmall)
                            Text(entry.result)
                            Text("${time.format(Date(entry.time))} · ${rooms[entry.room].orEmpty()} · 成员 #${entry.member}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { Button(enabled = !clearing, onClick = if (confirming) { { confirming = false } } else back) {
            Text(if (confirming) "取消" else "返回")
        } },
        dismissButton = {
            if (entries.isNotEmpty()) TextButton(enabled = !clearing, onClick = {
                if (!confirming) confirming = true
                else {
                    clearing = true
                    scope.launch {
                        try {
                            val cleared = withContext(Dispatchers.IO) {
                                runCatching {
                                    val keys = historyRoomNames(account, group).keys.intersect(rooms.keys)
                                    check(WeApi.selfWxId == account)
                                    GroupManagementHistory.clear(account, keys)
                                }.isSuccess
                            }
                            if (cleared) reload++ else {
                                confirming = false
                                message = "未清除，请检查账号和群聊状态。"
                            }
                        } finally { clearing = false }
                    }
                }
            }) { Text(if (confirming) "确认清除" else "清除记录") }
        },
    )
}

private fun historyRoomNames(account: String, group: String?) =
    GroupManagementTools.rooms(account, group).mapKeys { GroupManagementHistory.roomKey(account, it.key) }

@Composable
internal fun MemberExportPage(account: String, group: String, back: () -> Unit) {
    var name by remember { mutableStateOf<String?>(null) }
    var includeIds by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("正在核对群聊和管理权限…") }
    val scope = rememberCoroutineScope()
    LaunchedEffect(account, group) {
        name = withContext(Dispatchers.IO) {
            runCatching {
                check(KeywordKickMember.isManager(group, account))
                GroupManagementTools.rooms(account, group).getValue(group)
            }.getOrNull()
        }
        message = if (name == null) "仅限群主或管理员。无法确认权限时不导出。"
        else "将昵称、群昵称保存到手机的公开下载目录 Download/WCX。已隐藏的联系人会被跳过。请确认有权保存名单，注意文件隐私。"
    }
    AlertDialogContent(
        title = { Text("导出本群成员") },
        text = { DefaultColumn(scrollable = true) {
            name?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            Text(message)
            if (name != null && !busy && !saved) {
                ManagementSwitch("附加微信 ID、微信号和备注", includeIds) { includeIds = it }
            }
        } },
        confirmButton = {
            if (name != null && !saved) Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try {
                        message = withContext(Dispatchers.IO) {
                            GroupManagementTools.exportMembers(account, group, includeIds)
                        }
                        saved = true
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        message = "导出失败，请检查群权限、成员变化和下载目录权限后重试。"
                    } finally { busy = false }
                }
            }) { Text(if (busy) "导出中…" else "确认导出 CSV") }
        },
        dismissButton = { TextButton(onClick = back) { Text(if (busy) "取消" else "返回") } },
    )
}

@Composable
internal fun AdExemptSelector(account: String, group: String?, initial: Set<String>, back: () -> Unit, save: (Set<String>) -> Unit) {
    var choices by remember { mutableStateOf<List<WeContact>?>(null) }
    LaunchedEffect(account, group) {
        choices = withContext(Dispatchers.IO) {
            runCatching { GroupManagementTools.exemptChoices(account, group) }.getOrDefault(emptyList())
        }
    }
    val contacts = choices
    if (contacts.isNullOrEmpty()) {
        AlertDialogContent(
            title = { Text("广告清理豁免") },
            text = { Text(if (contacts == null) "加载中…" else "暂无可选成员，原有名单保留。") },
            confirmButton = { Button(onClick = back) { Text("返回") } },
        )
    } else {
        val ids = remember(contacts) { contacts.map { it.wxId }.toSet() }
        ContactsSelector(title = if (group == null) "选择豁免的好友" else "选择本群豁免成员",
            contacts = contacts, initialSelectedWxIds = initial.intersect(ids), onDismiss = back,
            onConfirm = { selected ->
                // Do not silently drop existing exclusions absent from the local contact cache.
                if (WeApi.selfWxId == account) save((initial - ids) + selected.intersect(ids))
                back()
            })
    }
}

@Composable
internal fun InviteOverviewPage(account: String, back: () -> Unit) {
    var groups by remember { mutableStateOf(emptyList<WeGroup>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var choosing by remember { mutableStateOf(false) }
    var days by remember { mutableStateOf(7) }
    var result by remember { mutableStateOf("") }
    LaunchedEffect(account) {
        groups = withContext(Dispatchers.IO) {
            runCatching { WeDatabaseApi.getGroups().filter { groupAutomationAllowed(account, it.wxId) } }.getOrDefault(emptyList())
        }
    }
    if (choosing) {
        ContactsSelector("选择要查看的群", groups, selected, { choosing = false }, { selected = it; choosing = false })
        return
    }
    LaunchedEffect(selected, days, groups) {
        result = if (selected.isEmpty()) "仅在查看时统计所选群的本地系统消息，不新增后台监听。" else "统计中…"
        if (selected.isNotEmpty()) {
            val range = days
            val chosen = groups.filter { it.wxId in selected }
            result = withContext(Dispatchers.IO) {
                val job = currentCoroutineContext()
                chosen.joinToString("\n\n") { room ->
                    job.ensureActive()
                    val id = room.wxId
                    if (!GroupChatManage.permitted(account, id)) return@joinToString "群聊不可用"
                    val top = runCatching { GroupStats.inviteTop(account, id, range) }.getOrDefault("暂不可用")
                    if (!GroupChatManage.permitted(account, id)) "群聊不可用"
                    else "${room.displayName.ifBlank { "未命名群聊" }}\n$top"
                }
            }
        }
    }
    AlertDialogContent(
        title = { Text("各群邀请榜首") },
        text = { DefaultColumn(scrollable = true) {
            ManagementRow("选择群聊", "已选 ${selected.size} 个群") { choosing = true }
            listOf(7, 30, 90).forEach { range ->
                ManagementRow("近 $range 天", if (range == days) "已选" else null) { days = range }
            }
            Text(result)
        } },
        confirmButton = { Button(onClick = back) { Text("返回") } },
    )
}

@Composable
internal fun ManagementPausePage(account: String, back: () -> Unit) {
    var rooms by remember { mutableStateOf<List<WeGroup>?>(null) }
    var initial by remember { mutableStateOf(emptySet<String>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var choosing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(account) {
        rooms = withContext(Dispatchers.IO) {
            runCatching {
                check(WeDatabaseApi.currentAiAccount() == account)
                WeDatabaseApi.getGroups().filter { groupAutomationAllowed(account, it.wxId) }
                    .also { check(WeDatabaseApi.currentAiAccount() == account) }
            }.getOrDefault(emptyList())
        }
        initial = GroupManagementStore.pausedGroups(account).intersect(rooms.orEmpty().map { it.wxId }.toSet())
        selected = initial
    }
    if (choosing) {
        ContactsSelector("勾选要暂停的群", rooms.orEmpty(), selected, { choosing = false }, {
            selected = it
            failed = false
            choosing = false
        })
        return
    }
    val pause = selected - initial
    val resume = initial - selected
    fun names(ids: Set<String>) = rooms.orEmpty().filter { it.wxId in ids }
        .joinToString("、") { it.displayName.ifBlank { "未命名群聊" } }
    AlertDialogContent(
        title = { Text("批量暂停与恢复") },
        text = { DefaultColumn(scrollable = true) {
            Text("暂停所选群的广告清理、签到、关键词移出、进退群提醒和入群欢迎语。取消勾选后按原设置恢复，不补发以前的消息。")
            when {
                rooms == null -> Text("加载群聊中…")
                rooms.isNullOrEmpty() -> Text("暂无可调整的群聊。")
                else -> ManagementRow("选择暂停的群", "已选 ${selected.size} 个群") { choosing = true }
            }
            if (pause.isNotEmpty()) Text("将暂停 ${pause.size} 个群：${names(pause)}")
            if (resume.isNotEmpty()) Text("将恢复 ${resume.size} 个群：${names(resume)}")
            if (failed) Text("群聊状态已变化，请返回重试。", color = MaterialTheme.colorScheme.error)
        } },
        confirmButton = { Button(enabled = pause.isNotEmpty() || resume.isNotEmpty(), onClick = {
            if (runCatching { GroupManagementStore.updatePaused(account, pause, resume) }.isSuccess) back()
            else failed = true
        }) { Text("确认调整") } },
        dismissButton = { TextButton(onClick = back) { Text("取消") } },
    )
}
