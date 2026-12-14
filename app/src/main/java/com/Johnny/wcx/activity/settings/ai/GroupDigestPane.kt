package com.Johnny.wcx.activity.settings.ai

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Icon
import com.Johnny.wcx.ui.dashboard.WcxIcons
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.ai.group.GroupDigest
import com.Johnny.wcx.ai.group.GroupDigestConfig
import com.Johnny.wcx.ai.group.GroupDigestRunner
import com.Johnny.wcx.ai.group.GroupDigestScheduler
import com.Johnny.wcx.ai.group.GroupDigestStore
import com.Johnny.wcx.ai.group.MAX_INTERVAL_MINUTES
import com.Johnny.wcx.ai.group.MIN_INTERVAL_MINUTES
import com.Johnny.wcx.ai.group.PRESET_INTERVALS
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.features.ai.AiConfig.Purpose
import com.Johnny.wcx.features.ai.AiForegroundText
import com.Johnny.wcx.siwc.SiwcTextTask
import com.Johnny.wcx.siwc.SiwcUse
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.models.IWeContact
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.ContactsSelector
import com.Johnny.wcx.ui.utils.showComposeDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ColumnScope.GroupDigestPane(
    context: Context,
    account: String,
    selected: String?,
    select: (String?) -> Unit,
) {
    var listRevision by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    if (selected != null) {
        key(account, selected) {
            GroupDigestDetail(context, account, selected) { select(null) }
        }
        return
    }

    val groups by loadDigestGroups(account, listRevision)
    val scope = rememberCoroutineScope()
    TextButton(onClick = {
        showAddDigestGroups(context, account) { added, requested ->
            message = if (added == requested) "已添加 $added 个群聊" else "已添加 $added 个群聊，部分群聊保存失败。"
            listRevision++
        }
    }) { Text("添加群聊") }
    if (message.isNotBlank()) WorkbenchStatus(message)
    GroupDigestGroupList(
        groups, "请先添加群聊。",
        onRemove = { group ->
            confirmRemoveGroup(context, group.name) {
                scope.launch {
                    val removed = withContext(Dispatchers.IO) { GroupDigestStore.deleteConfig(group.groupId, account) }
                    message = if (removed) "已移除「${group.name}」" else "无法移除群聊。"
                    listRevision++
                }
            }
        },
    ) { select(it.groupId) }
}

private fun confirmRemoveGroup(context: Context, name: String, onConfirm: () -> Unit) =
    confirmAiAction(context, "移除群聊", "移除「$name」会删除其摘要设置和历史。", "移除", onConfirm)

private fun showAddDigestGroups(
    context: Context,
    account: String,
    onAdded: (Int, Int) -> Unit,
) = showComposeDialog(context) {
    val groups by produceState<List<IWeContact>?>(null, account) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (GroupDigestStore.accountId() != account) return@runCatching emptyList()
                val existing = GroupDigestStore.loadGroups(account).mapTo(HashSet()) { it.groupId }
                WeDatabaseApi.getGroups().filterNot { it.wxId in existing }
                    .takeIf { GroupDigestStore.accountId() == account }.orEmpty()
            }.getOrDefault(emptyList())
        }
    }
    val options = groups
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    when {
        options.isNullOrEmpty() || saving -> AlertDialogContent(
            title = { Text("添加群聊") },
            text = {
                Text(when {
                    saving -> "正在添加群聊…"
                    options == null -> "正在读取群聊…"
                    else -> "没有可添加的群聊。"
                })
            },
            confirmButton = { if (!saving) TextButton(onClick = onDismiss) { Text("关闭") } },
        )
        else -> ContactsSelector("添加群聊", options, emptySet(), onDismiss) { ids ->
            if (ids.isNotEmpty() && !saving) {
                saving = true
                scope.launch {
                    val added = withContext(Dispatchers.IO) {
                        options.count {
                            it.wxId in ids && GroupDigestStore.saveConfig(
                                GroupDigestConfig(
                                    groupId = it.wxId,
                                    name = it.displayName,
                                    avatarUrl = it.avatarUrl,
                                ),
                                account,
                            )
                        }
                    }
                    onAdded(added, ids.size)
                    onDismiss()
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.GroupDigestDetail(
    context: Context,
    account: String,
    id: String,
    onRemoved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var config by remember { mutableStateOf<GroupDigestConfig?>(null) }
    var loading by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    LaunchedEffect(revision) {
        while (true) {
            val state = withContext(Dispatchers.IO) {
                GroupDigestStore.markRead(id, account) to GroupDigestRunner.isRunning(id, account)
            }
            config = state.first
            running = state.second
            loading = false
            delay(if (running) 500 else 1500)
        }
    }
    val saved = config
    if (saved == null) {
        AiHint(if (loading) "正在读取群聊摘要…" else "群聊已移除或暂时无法读取。", Modifier.padding(16.dp))
        return
    }
    val name = saved.name.ifBlank { id }
    var managing by remember(id) { mutableStateOf(false) }
    val binding = remember(account) { AiConfig.selection(Purpose.GROUP_DIGEST)?.takeIf { it.account == account }?.id }
    val authorized = binding != null && saved.scheduleBinding == binding
    val chatGpt = AiConfig.manualRoute(SiwcUse.GROUP_DIGEST, account)?.kind == AiConfig.ManualKind.CHATGPT
    val manualBinding = AiConfig.bindingId(Purpose.GROUP_DIGEST, SiwcUse.GROUP_DIGEST)

    fun changeSchedule(enabled: Boolean, intervalMinutes: Int, expected: String? = null) {
        saving = true
        scope.launch {
            message = withContext(Dispatchers.IO) {
                val currentBinding = AiConfig.bindingId(Purpose.GROUP_DIGEST)
                when {
                    GroupDigestStore.accountId() != account -> "微信账号已切换，请重新打开工作台。"
                    enabled && (expected == null || expected != currentBinding) -> "模型配置已变化，请重新确认。"
                    else -> {
                        val config = GroupDigestStore.update(id, account = account) {
                            it.copy(
                                enabled = enabled,
                                intervalMinutes = intervalMinutes,
                                anchorAt = if (enabled) System.currentTimeMillis() else 0,
                                scheduleBinding = expected.orEmpty(),
                            )
                        }
                        if (config == null) {
                            "定时设置保存失败。"
                        } else {
                            if (!enabled) GroupDigestScheduler.cancel(id, account)
                            ""
                        }
                    }
                }
            }
            saving = false
            revision++
        }
    }

    fun enableSchedule(intervalMinutes: Int) {
        val destination = AiConfig.selection(Purpose.GROUP_DIGEST)?.takeIf { it.account == account } ?: return
        val sameAuthorization = saved.enabled && saved.scheduleBinding == destination.id
        val start = if (sameAuthorization) "沿用原授权的起点" else "从本次授权起"
        confirmAiAction(
            context,
            if (sameAuthorization) "更改摘要频率" else "启用定时摘要",
            "每 ${intervalLabel(intervalMinutes)}处理群聊「$name」的消息。${start}读取尚未覆盖的群聊记录，最多回看 7 天。范围内的文字、消息时间和发言人名称会自动发送给 ${destination.displayName()}，$MEDIA_PLACEHOLDERS。可随时关闭定时。",
            if (sameAuthorization) "保存频率" else "启用定时",
        ) { changeSchedule(true, intervalMinutes, destination.id) }
    }

    fun runNow() {
        if (AiConfig.manualRoute(SiwcUse.GROUP_DIGEST, account)?.kind == AiConfig.ManualKind.CHATGPT) {
            if (com.Johnny.wcx.ai.AiAssistantTools.visible(id)) AiForegroundText.open(context, account, SiwcTextTask.GROUP_DIGEST)
            return
        }
        val destination = AiConfig.selection(Purpose.GROUP_DIGEST, SiwcUse.GROUP_DIGEST)?.takeIf { it.account == account }
            ?: return
        val expected = destination.id
        val window = saved
        val fromSec = window.windowSec(System.currentTimeMillis()).first
        val since = timeLabel(fromSec * 1000L)
        confirmAiAction(
            context,
            "生成群聊摘要",
            "将群聊「$name」从约 $since 到开始生成时的文字、消息时间和发言人名称发送给 ${destination.displayName()}，$MEDIA_PLACEHOLDERS。",
            "开始生成",
        ) {
            saving = true
            scope.launch {
                message = withContext(Dispatchers.IO) {
                    val current = GroupDigestStore.readConfig(id, account)
                    when {
                        GroupDigestStore.accountId() != account -> "微信账号已切换，请重新打开工作台。"
                        AiConfig.bindingId(Purpose.GROUP_DIGEST, SiwcUse.GROUP_DIGEST) != expected -> "手动模型配置已变化，请重新确认。"
                        current == null -> "群聊已移除或暂时无法读取。"
                        current.recordId != window.recordId ||
                            current.lastSlotEnd != window.lastSlotEnd || current.intervalMinutes != window.intervalMinutes ->
                            "摘要的消息范围已变化，请重新确认。"
                        GroupDigestRunner.start(
                            id, manual = true, account = account, expectedBinding = expected, notBeforeSec = fromSec
                        ) -> ""
                        else -> "已有摘要任务正在运行，或当前无法开始。"
                    }
                }
                saving = false
                revision++
            }
        }
    }

    fun removeGroup() {
        confirmRemoveGroup(context, name) {
            saving = true
            scope.launch {
                val removed = withContext(Dispatchers.IO) { GroupDigestStore.deleteConfig(id, account) }
                saving = false
                if (removed) onRemoved() else message = "无法移除群聊。"
            }
        }
    }

    val idle = !saving && !running
    val latest = saved.digests.lastOrNull()
    val history = saved.digests.asReversed().drop(1)
    LazyColumn(Modifier.fillMaxWidth().weight(1f),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        item {
            AiPanel {
                Row(Modifier.fillMaxWidth().clickable { managing = !managing }
                    .heightIn(min = 87.dp).padding(start = 18.dp, end = 14.dp, top = 13.dp, bottom = 13.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AiAvatar(saved.avatarUrl, group = true)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(name, fontSize = 18.sp, lineHeight = 25.sp, fontWeight = FontWeight.Bold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        when {
                            saved.enabled && authorized -> {
                                val next = saved.nextRunAt(System.currentTimeMillis())
                                Row(verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    AiChip("每 ${intervalLabel(saved.intervalMinutes)}", AiTint.GREEN, compact = true)
                                    AiHint("下次 ${aiTimestamp(next)}")
                                }
                            }
                            saved.enabled -> AiHint("定时已暂停。请选择模型并重新确认。")
                            else -> AiHint("定时已关闭")
                        }
                    }
                    Icon(WcxIcons.Clock3, if (managing) "收起群聊设置" else "定时、工作群与管理", Modifier.size(22.dp))
                }
                if (managing) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    HorizontalDivider(color = AiTone.line)
                    if (saved.enabled && authorized) AiHint("下次 ${timeLabel(saved.nextRunAt(System.currentTimeMillis()))}")
                    FrequencyChoice(saved.intervalMinutes, idle && (!saved.enabled || binding != null)) { minutes ->
                        if (saved.enabled) enableSchedule(minutes) else changeSchedule(false, minutes)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!saved.enabled || !authorized) {
                            TextButton(enabled = idle && binding != null, onClick = { enableSchedule(saved.intervalMinutes) }) {
                                Text(if (saved.enabled) "重新确认定时" else "开启定时")
                            }
                        }
                        if (saved.enabled) {
                            TextButton(enabled = !saving, onClick = { changeSchedule(false, saved.intervalMinutes) }) {
                                Text("关闭定时")
                            }
                        }
                    }
                    HorizontalDivider(color = AiTone.line)
                    var focus by remember(account, id, saved.recordId, saved.summaryFocus) { mutableStateOf(saved.summaryFocus) }
                    OutlinedTextField(focus, { focus = it.take(500) }, modifier = Modifier.fillMaxWidth(),
                        label = { Text("本群摘要重点（可选）") }, minLines = 2, maxLines = 5,
                        placeholder = { Text("例如：只关注上线时间、负责人和未解决的问题") })
                    AiHint("通过 API 生成摘要时会使用此偏好，ChatGPT 摘要只处理你在独立页提供的文字。")
                    Row {
                        TextButton(enabled = idle && focus.isNotEmpty(), onClick = { focus = "" }) { Text("清空") }
                        TextButton(enabled = idle && focus.trim() != saved.summaryFocus, onClick = {
                            val requested = focus.trim()
                            saving = true
                            scope.launch {
                                try {
                                    val result = withContext(Dispatchers.IO) {
                                        GroupDigestStore.update(id, account) { current ->
                                            if (current.recordId != saved.recordId || current.summaryFocus != saved.summaryFocus ||
                                                GroupDigestRunner.isRunning(id, account)) current
                                            else current.copy(summaryFocus = requested)
                                        }
                                    }
                                    message = if (result?.recordId == saved.recordId && result.summaryFocus == requested) {
                                        config = result
                                        "已保存本群摘要重点"
                                    } else "群设置或运行状态已变化，请稍后再试。"
                                } finally {
                                    saving = false
                                    revision++
                                }
                            }
                        }) { Text("保存重点") }
                    }
                    AiWorkGroupSettings(context, account, saved)
                    TextButton(enabled = !saving, onClick = ::removeGroup) { Text("移除群聊") }
                }
            }
            if (!managing && saved.workGroup) WorkGroupReportButton(context, account, saved)
            if (message.isNotBlank()) WorkbenchStatus(message)
            if (running) WorkbenchStatus("正在生成摘要…")
            if (saved.lastError.isNotBlank() && !running) WorkbenchStatus(saved.lastError)
            if (chatGpt) WorkbenchStatus("ChatGPT 摘要仅整理你粘贴的文字；结果不写入摘要历史。")
            else if (manualBinding == null) WorkbenchStatus("请在「模型管理 → 手动使用」选择群聊摘要模型。")
            AiHeading("最新摘要") { if (latest != null) AiHint(aiTimestamp(latest.createdAt, labelToday = true)) }
        }
        if (latest == null) item {
            AiPanel { AiHint("暂无摘要", Modifier.padding(18.dp)) }
        } else item(key = latest.id) {
            DigestCard(context, account, saved.groupId, latest, latest = true)
        }
        if (history.isNotEmpty()) {
            item { AiHeading("历史摘要") }
            itemsIndexed(history, key = { _, digest -> digest.id }) { index, digest ->
                DigestCard(context, account, saved.groupId, digest, first = index == 0, last = index == history.lastIndex)
            }
        }
    }
    AiActions {
        if (running) AiAction("取消生成", Modifier.fillMaxWidth(), icon = WcxIcons.X, enabled = !saving, secondary = true) {
            GroupDigestRunner.cancel(id, account)
            revision++
        } else AiAction(if (chatGpt) "用 ChatGPT 生成摘要" else "生成新摘要", Modifier.fillMaxWidth(),
            enabled = idle && (chatGpt || manualBinding != null), onClick = ::runNow)
    }
}

@Composable
private fun FrequencyChoice(current: Int, enabled: Boolean, choose: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var custom by remember { mutableStateOf(false) }
    var hours by remember { mutableStateOf("") }
    Column {
        TextButton(enabled = enabled, onClick = { expanded = true }) {
            Text("频率：每 ${intervalLabel(current)}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PRESET_INTERVALS.forEach { minutes ->
                DropdownMenuItem(
                    text = { Text("每 ${intervalLabel(minutes)}") },
                    onClick = {
                        expanded = false
                        custom = false
                        if (minutes != current) choose(minutes)
                    },
                )
            }
            DropdownMenuItem(text = { Text("自定义频率") }, onClick = {
                expanded = false
                custom = true
                hours = (current / 60).toString()
            })
        }
        if (custom) {
            OutlinedTextField(
                value = hours,
                onValueChange = { hours = it.filter(Char::isDigit).take(3) },
                label = { Text("小时（1～168）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                enabled = enabled,
            )
            val minutes = hours.toIntOrNull()?.times(60)
                ?.takeIf { it in MIN_INTERVAL_MINUTES..MAX_INTERVAL_MINUTES }
            TextButton(enabled = enabled && minutes != null, onClick = {
                custom = false
                if (minutes != null && minutes != current) choose(minutes)
            }) { Text("确认频率") }
        }
    }
}

@Composable
internal fun DigestCard(
    context: Context, account: String, groupId: String, digest: GroupDigest,
    latest: Boolean = false, first: Boolean = true, last: Boolean = true,
) {
    var expanded by remember(digest.id, latest) { mutableStateOf(false) }
    AiPanel(first = first, last = last) {
        if (!first) AiDivider()
        if (!latest) {
            AiLink(digest.headline, WcxIcons.FileText, trailing = aiTimestamp(digest.createdAt), minHeight = 63.dp) {
                expanded = !expanded
            }
        }
        if (latest || expanded) {
            Column(Modifier.fillMaxWidth().then(
                if (latest) Modifier.clickable(onClickLabel = "摘要详情与分享") { expanded = !expanded } else Modifier
            ).padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                if (latest) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(WcxIcons.Sparkles, null, Modifier.size(20.dp), AiTint.BLUE.ink)
                    Text(digest.headline, fontSize = 16.sp, lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold, color = AiTint.BLUE.ink)
                }
                digest.points.forEachIndexed { index, point ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AiChip((index + 1).toString(), AiTint.BLUE, compact = true)
                        Text(point, fontSize = 15.sp, lineHeight = 26.sp)
                    }
                }
                if (digest.todos.isNotEmpty()) {
                    HorizontalDivider(color = AiTone.line)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(WcxIcons.ListChecks, null, Modifier.size(20.dp))
                        Text("待办事项", Modifier.weight(1f), fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
                        AiChip("${digest.todos.size} 项", AiTint.GREEN, compact = true)
                    }
                    val color = AiTint.GREEN.ink
                    digest.todos.forEach { task ->
                        Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                            Canvas(Modifier.padding(top = 5.dp).size(15.dp)) {
                                drawCircle(color, radius = size.minDimension / 2 - 1.dp.toPx(), style = Stroke(1.2.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))))
                            }
                            Text(task, fontSize = 15.sp, lineHeight = 25.sp)
                        }
                    }
                }
                digest.workProgress?.let {
                    Text("当时的工作进度", style = MaterialTheme.typography.labelLarge)
                    Text(it.displayText())
                }
                if (digest.sampled) WorkbenchStatus("消息较多，本条摘要按最近的部分消息生成。")
                if (expanded) {
                    AiHint(timeLabel(digest.createdAt) + if (digest.manual) " · 手动" else "")
                    AiHint("${timeLabel(digest.fromSec * 1000L)} 至 ${timeLabel(digest.toSec * 1000L)} · ${digest.messageCount} 条")
                    val shareText = remember(digest) { buildString {
                        if (digest.points.isNotEmpty()) appendLine("要点").appendLine(digest.points.joinToString("\n") { "• $it" })
                        if (digest.todos.isNotEmpty()) appendLine("待办").appendLine(digest.todos.joinToString("\n") { "• $it" })
                        digest.workProgress?.let { appendLine("当时的工作进度").appendLine(it.displayText()) }
                    }.ifBlank { digest.headline } }
                    AiShareImageButton(context, account, digest.headline, shareText, timeLabel(digest.createdAt)) {
                        com.Johnny.wcx.ai.AiAssistantTools.visible(groupId)
                    }
                }
            }
        }
    }
}

internal fun intervalLabel(minutes: Int): String = when {
    minutes % 1440 == 0 -> "${minutes / 1440} 天"
    minutes % 60 == 0 -> "${minutes / 60} 小时"
    else -> "$minutes 分钟"
}
