package com.Johnny.wcx.activity.settings.ai

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.WcxIcons
import java.time.LocalDate
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.ai.AiAuditPlan
import com.Johnny.wcx.ai.AiAutoIncrementalScheduler
import com.Johnny.wcx.ai.AiFriend
import com.Johnny.wcx.ai.AiFriends
import com.Johnny.wcx.ai.AiMemoryIndex
import com.Johnny.wcx.ai.AiProfile
import com.Johnny.wcx.ai.AiProfileAudit
import com.Johnny.wcx.ai.AiProfileInitializer
import com.Johnny.wcx.ai.AiProfileState
import com.Johnny.wcx.ai.AiProfileStore
import com.Johnny.wcx.ai.AiTools
import com.Johnny.wcx.ai.ProfileChange
import com.Johnny.wcx.ai.recorded
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.features.ai.AiConfig.Purpose
import com.Johnny.wcx.features.api.core.models.IWeContact
import com.Johnny.wcx.features.api.core.models.WeContact
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.utils.showComposeDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun ColumnScope.FriendArchivePane(
    context: Context,
    account: String,
    friend: IWeContact?,
    autoOnly: Boolean,
    select: (IWeContact?) -> Unit,
) {
    if (friend == null) {
        ManagedFriendArchives(context, account, autoOnly) { select(it) }
        return
    }

    key(account, friend.wxId) {
        FriendArchiveDetail(context, account, friend, autoOnly) { select(null) }
    }
}

@Composable
private fun ColumnScope.FriendArchiveDetail(
    context: Context,
    account: String,
    friend: IWeContact,
    showSettings: Boolean,
    onDelete: () -> Unit,
) {
    val wxId = friend.wxId
    val name = friend.displayName.ifBlank { wxId }
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<AiProfile?>(null) }
    var loading by remember { mutableStateOf(true) }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var applying by remember { mutableStateOf(false) }
    var fromYear by remember { mutableStateOf<Int?>(null) }
    var section by remember { mutableStateOf(if (showSettings) "设置" else "记忆") }
    var onlyEvents by remember { mutableStateOf(false) }
    val selection = remember(revision) {
        AiConfig.selection(Purpose.FRIEND_PROFILE)?.takeIf { it.account == account }
    }
    val configured = selection != null
    LaunchedEffect(revision) {
        while (true) {
            val state = withContext(Dispatchers.IO) {
                AiProfileStore.readProfile(wxId, account) to
                    (AiProfileInitializer.isRunning(wxId) || AiProfileAudit.isRunning(wxId))
            }
            profile = state.first
            running = state.second
            loading = false
            delay(if (running) 500 else 1500)
        }
    }

    val saved = profile
    val pendingAudit = saved?.pendingAudit
    var selectedAudit by remember(pendingAudit) { mutableStateOf(emptySet<String>()) }
    val busy = loading || running || applying || saved?.busy == true
    val ready = saved?.isReady == true
    val resumableAudit = ready && saved.auditBasis.isNotBlank() && saved.progressTotal > 0
    val hasCheckpoint = !busy && saved?.state == AiProfileState.FAILED
    val resume by produceState<AiProfileInitializer.Plan?>(null, hasCheckpoint, saved?.progressDone, revision) {
        value = if (hasCheckpoint) withContext(Dispatchers.IO) {
            AiProfileInitializer.resumePlan(wxId, account = account)
        } else null
    }
    val shouldPreview = !busy && !ready
    val preview by produceState<AiProfileInitializer.Plan?>(null, shouldPreview, fromYear, revision) {
        value = if (shouldPreview) withContext(Dispatchers.IO) {
            AiProfileInitializer.preview(wxId, fromYear, account = account)
        } else null
    }

    fun startInitialArchive(plan: AiProfileInitializer.Plan, binding: String): Boolean {
        if (AiProfileStore.readProfile(wxId, account) == null) {
            val contact = friend as? WeContact
            val initial = AiFriend(
                wxId = wxId,
                nickname = friend.nickname,
                remark = contact?.remarkName.orEmpty(),
                pyInitial = contact?.initialNickname.orEmpty(),
                quanPin = contact?.nicknamePinyin.orEmpty(),
                avatarUrl = friend.avatarUrl,
            )
            if (!AiFriends.add(initial, account) && AiProfileStore.readProfile(wxId, account) == null) {
                return false
            }
        }
        return AiProfileInitializer.start(wxId, plan, account = account, expectedBinding = binding)
    }

    fun startRequest(title: String, description: String, action: (String) -> Boolean) {
        val purpose = Purpose.FRIEND_PROFILE
        val destination = AiConfig.selection(purpose)?.takeIf { it.account == account } ?: return
        val binding = destination.id
        confirmAiAction(context, title, "$description\n\n模型：${destination.displayName()}", "确认开始") {
            applying = true
            scope.launch {
                message = withContext(Dispatchers.IO) {
                    when {
                        AiProfileStore.accountId() != account -> "微信账号已切换，请重新打开工作台。"
                        AiConfig.bindingId(purpose) != binding -> "模型配置已变化，请重新确认。"
                        action(binding) -> ""
                        else -> "未能启动，档案或模型状态已变化，请重试。"
                    }
                }
                applying = false
                revision++
            }
        }
    }

    fun editProfile(archiveContent: Boolean = true, transform: (AiProfile) -> AiProfile?) {
        if (applying) return
        applying = true
        scope.launch {
            var edited = false
            val result = withContext(Dispatchers.IO) {
                AiProfileStore.patchProfile(wxId, account = account) { before ->
                    if (archiveContent && (before.busy || before.pendingAudit != null || !before.isReady)) {
                        before
                    } else {
                        val after = transform(before)
                        if (after == null) {
                            before
                        } else {
                            edited = true
                            val change = ProfileChange.diffOf(before, after, "手动编辑", System.currentTimeMillis())
                            after.copy(changes = before.changes.recorded(change))
                        }
                    }
                }
            }
            message = if (result != null && edited) "档案已保存。" else "档案已变化或保存失败，请重新打开条目。"
            if (result != null && edited) AiAutoIncrementalScheduler.wake()
            applying = false
            revision++
        }
    }

    fun applyAudit(plan: AiAuditPlan, accept: Boolean) {
        applying = true
        scope.launch {
            message = withContext(Dispatchers.IO) {
                if (accept) {
                    if (AiProfileAudit.apply(wxId, plan, account = account) != null) "审查建议已应用。"
                    else "审查建议已变化或无法保存，请重新查看。"
                } else {
                    AiProfileAudit.discard(wxId, plan, account = account)
                    if (AiProfileStore.readProfile(wxId, account)?.pendingAudit == null) "审查建议已舍弃。"
                    else "审查建议已变化或无法保存，请重新查看。"
                }
            }
            applying = false
            revision++
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(section) { listState.scrollToItem(0) }
    LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(), state = listState,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(if (section == "记忆" && ready) 0.dp else 8.dp),
    ) {
        item {
            ArchiveHeader(name, friend.avatarUrl.ifBlank { saved?.avatarUrl.orEmpty() }, saved)
            if (!configured) WorkbenchStatus("请在「助手设置 → 模型配置」选择好友档案模型。")
            if (loading) WorkbenchStatus("正在读取档案…")
            if (running || saved?.busy == true) {
                WorkbenchStatus(saved?.progress?.ifBlank { "正在处理档案…" } ?: "正在处理档案…")
            } else if (!saved?.progress.isNullOrBlank()) {
                WorkbenchStatus(saved.progress)
            }
            saved?.lastError?.let { WorkbenchStatus(it) }
            if (message.isNotBlank()) WorkbenchStatus(message)
            if (section == "设置" && !saved?.sourceRange.isNullOrBlank()) WorkbenchStatus("档案覆盖 ${saved.sourceRange}")
        }
        if (shouldPreview) {
            val plan = preview?.takeIf { it.fromYear == fromYear }
            item {
                if (plan == null) {
                    WorkbenchStatus("正在查询本地聊天记录…")
                } else {
                    YearChoice(fromYear, plan.years) { fromYear = it }
                    plan.emptyReason?.let { WorkbenchStatus(it) }
                    if (plan.totalLines > 0) {
                        WorkbenchStatus("${historyRange(plan)} · ${plan.totalLines} 条文字 · ${plan.slices.size} 批")
                    }
                    Button(
                        onClick = {
                            startRequest(
                                "整理好友档案",
                                "将你与好友「$name」在 ${historyRange(plan)} 的私聊记录（${plan.totalLines} 条文字，分 ${plan.slices.size} 批，$MEDIA_PLACEHOLDERS）发送到所选模型。整理时也会发送档案中的已有标签。",
                            ) { expected -> startInitialArchive(plan, expected) }
                        },
                        enabled = configured && plan.emptyReason == null && plan.slices.isNotEmpty(),
                    ) { Text(if (resume?.incremental == false) "按新范围开始" else "开始整理") }
                }
            }
        }
        val resumePlan = resume
        if (resumePlan != null && saved != null && !busy) {
            item {
                val done = saved.progressDone
                TextButton(enabled = configured, onClick = {
                    startRequest(
                        "继续整理",
                        "将与好友「$name」在 ${historyRange(resumePlan)} 内尚未处理的私聊记录（$MEDIA_PLACEHOLDERS）和已有标签发送到所选模型。已完成 $done / ${resumePlan.slices.size} 批。",
                    ) { expected -> AiProfileInitializer.start(wxId, resumePlan, done, account = account, expectedBinding = expected) }
                }) { Text("继续上次整理") }
                if (!resumePlan.incremental) {
                    TextButton(enabled = configured, onClick = {
                        startRequest(
                            "从头开始整理",
                            "将与好友「$name」在 ${historyRange(resumePlan)} 的私聊记录（${resumePlan.totalLines} 条文字，$MEDIA_PLACEHOLDERS）从第一批重新发送到所选模型，并使用已保存的标签作为参考。",
                        ) { expected ->
                            AiProfileInitializer.start(wxId, resumePlan, account = account, expectedBinding = expected, restart = true)
                        }
                    }) { Text("从头开始") }
                }
            }
        }
        if (saved != null) {
            val tabs = listOf("记忆", "标签", "变动")
            if (section != "设置") {
                item {
                    Spacer(Modifier.height(17.dp))
                    AiSegments(tabs, tabs.indexOf(section)) { section = tabs[it] }
                }
            }
            if (section == "设置") {
                if (ready) item {
                    TextButton(enabled = configured && !busy && (pendingAudit == null || resumableAudit), onClick = {
                        startRequest(
                            if (resumableAudit) "继续审查" else "审查档案",
                            "将好友「$name」档案中的标签与记忆发送到所选模型，检查重复和需要修改的条目。审查建议由你确认。",
                        ) { expected -> AiProfileAudit.start(wxId, resume = resumableAudit, account = account, expectedBinding = expected) }
                    }) { Text(if (resumableAudit) "继续审查" else "审查档案") }
                }
                friendArchiveSettings(context, account, name, saved, selection, !busy) { change ->
                    editProfile(archiveContent = false, transform = change)
                }
                item {
                    TextButton(enabled = !busy, onClick = {
                        confirmAiAction(
                            context,
                            "删除好友档案",
                            "将删除「$name」的本地标签、记忆、好友事件和档案设置，并停止此档案的自动功能。此操作无法撤销。",
                            "删除档案",
                        ) {
                            applying = true
                            scope.launch {
                                val deleted = withContext(Dispatchers.IO) { AiProfileStore.deleteProfile(wxId, account) }
                                if (deleted) {
                                    AiAutoIncrementalScheduler.wake()
                                    onDelete()
                                } else {
                                    message = "无法删除档案，请检查账号和存储状态后重试。"
                                    applying = false
                                }
                            }
                        }
                    }) { Text("删除档案", color = MaterialTheme.colorScheme.error) }
                }
            }
            if (pendingAudit != null) {
                auditItems(
                    plan = pendingAudit,
                    busy = busy,
                    selection = selectedAudit,
                    toggle = { id -> selectedAudit = if (id in selectedAudit) selectedAudit - id else selectedAudit + id },
                    discard = { applyAudit(pendingAudit, false) },
                    accept = {
                        val selected = pendingAudit.selectEntries(selectedAudit)
                        confirmAiAction(
                            context,
                            "应用审查建议",
                            "将根据已勾选的建议修改好友「$name」的档案，并舍弃本次未勾选的建议。",
                            "应用建议",
                        ) {
                            applyAudit(selected, true)
                        }
                    },
                )
            }
            if (section != "设置") profileItems(
                section = section,
                context = context,
                profile = saved,
                editable = ready && !busy && pendingAudit == null,
                onlyEvents = onlyEvents,
                toggleEvents = { onlyEvents = !onlyEvents },
            ) { change ->
                editProfile(transform = change)
            }
        }
    }
    if (saved != null) AiActions {
        AiAction(if (section == "设置") "返回档案" else "档案设置", Modifier.weight(1f),
            icon = WcxIcons.SlidersHorizontal, secondary = true) {
            section = if (section == "设置") "记忆" else "设置"
        }
        if (ready) AiAction("增量整理", Modifier.weight(1f), icon = WcxIcons.RefreshCcw,
            enabled = configured && !busy && pendingAudit == null) {
            startRequest(
                "增量整理",
                "将与好友「$name」上次已整理范围之后新增的私聊记录（$MEDIA_PLACEHOLDERS）和已有标签发送到所选模型，用于更新档案。",
            ) { expected -> AiProfileInitializer.startIncremental(wxId, account = account, expectedBinding = expected) }
        }
    }
}

@Composable
private fun ArchiveHeader(name: String, avatar: String, profile: AiProfile?) {
    val tags = profile?.tags.orEmpty().map { it.value.ifBlank { it.key } }.filter { it.isNotBlank() }.distinct().take(3)
    AiPanel {
        Box(Modifier.fillMaxWidth()) {
            ArchiveLandscape(Modifier.align(Alignment.TopEnd).fillMaxWidth(.37f).height(107.dp))
            Column(Modifier.fillMaxWidth().padding(start = 18.dp, top = 22.dp, end = 18.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    AiAvatar(avatar, size = 70.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(name, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (profile != null) {
                            val updated = maxOf(profile.initializedAt, profile.changes.lastOrNull()?.at ?: 0L)
                            val day = if (updated > 0) aiDate(updated) else null
                            val label = when (day) {
                                null -> "${profile.tags.size} 个标签"
                                LocalDate.now() -> "今天更新"
                                else -> "${day.monthValue} 月 ${day.dayOfMonth} 日更新"
                            }
                            AiHint("$label · ${profile.memories.size} 条记忆")
                        }
                    }
                }
                if (tags.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        val colors = listOf(AiTint.BLUE, AiTint.GREEN, AiTint.ORANGE)
                        tags.forEachIndexed { index, tag ->
                            AiChip(tag, colors[index], modifier = Modifier.weight(1f, fill = false))
                        }
                    }
                }
            }
        }
    }
}

private fun memoryTime(value: String): String {
    val day = runCatching { LocalDate.parse(value.substringBefore(' ')) }.getOrNull() ?: return value
    val today = LocalDate.now()
    val date = when {
        day == today -> "今天"
        day == today.minusDays(1) -> "昨天"
        day.year == today.year -> "${day.monthValue} 月 ${day.dayOfMonth} 日"
        else -> day.toString()
    }
    return value.substringAfter(' ', "").takeIf { it.isNotBlank() }?.let { "$date   $it" } ?: date
}


@Composable
private fun YearChoice(year: Int?, options: List<Int>, choose: (Int?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        TextButton(onClick = { expanded = true }, enabled = options.isNotEmpty()) {
            Text("起始年份：${year ?: "全部历史"}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            (listOf(null) + options).forEach {
                DropdownMenuItem(text = { Text(it?.toString() ?: "全部历史") }, onClick = {
                    expanded = false
                    choose(it)
                })
            }
        }
    }
}

private fun historyRange(plan: AiProfileInitializer.Plan): String {
    val zone = ZoneId.systemDefault()
    val from = Instant.ofEpochSecond(plan.fromSec).atZone(zone).toLocalDate()
    val to = Instant.ofEpochSecond(plan.toSec - 1).atZone(zone).toLocalDate()
    return "$from 至 $to"
}

private fun LazyListScope.auditItems(
    plan: AiAuditPlan,
    busy: Boolean,
    selection: Set<String>,
    toggle: (String) -> Unit,
    discard: () -> Unit,
    accept: () -> Unit,
) {
    item {
        HorizontalDivider()
        Text("待确认的审查建议", style = MaterialTheme.typography.titleSmall)
        if (plan.note.isNotBlank()) WorkbenchStatus(plan.note)
    }
    itemsIndexed(plan.mergeTags) { index, item ->
        AuditRow("mt$index", selection, busy, toggle, "合并标签 ${item.keys.joinToString("、")} → ${item.category}/${item.key}：${item.value}")
    }
    itemsIndexed(plan.deleteTags) { index, item ->
        AuditRow("dt$index", selection, busy, toggle, "删除标签 ${item.category}/${item.key} · ${item.reason}")
    }
    itemsIndexed(plan.mergeGroups) { index, item ->
        val originals = item.items.joinToString("、") { "${it.occurredAt} ${it.title}" }
        AuditRow("mm$index", selection, busy, toggle, "合并记忆 $originals → ${item.occurredAt} ${item.title}\n${item.detail}")
    }
    itemsIndexed(plan.deleteMemories) { index, item ->
        AuditRow("dm$index", selection, busy, toggle, "删除记忆 ${item.occurredAt} ${item.title} · ${item.reason}")
    }
    itemsIndexed(plan.markImportant) { index, item ->
        AuditRow("im$index", selection, busy, toggle, "标记关键事件 ${item.occurredAt} ${item.title} · ${item.reason}")
    }
    item {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(enabled = !busy, onClick = discard) { Text("舍弃建议") }
            TextButton(enabled = !busy && selection.isNotEmpty(), onClick = accept) { Text("应用已选建议") }
        }
    }
}

@Composable
private fun AuditRow(id: String, selection: Set<String>, busy: Boolean, toggle: (String) -> Unit, text: String) {
    val checked = id in selection
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(
            value = checked,
            enabled = !busy,
            role = Role.Checkbox,
            onValueChange = { toggle(id) },
        ).padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, enabled = !busy, onCheckedChange = null)
        Text(text)
    }
}

private fun AiAuditPlan.selectEntries(selection: Set<String>) = copy(
    mergeTags = mergeTags.filterIndexed { index, _ -> "mt$index" in selection },
    deleteTags = deleteTags.filterIndexed { index, _ -> "dt$index" in selection },
    mergeGroups = mergeGroups.filterIndexed { index, _ -> "mm$index" in selection },
    deleteMemories = deleteMemories.filterIndexed { index, _ -> "dm$index" in selection },
    markImportant = markImportant.filterIndexed { index, _ -> "im$index" in selection },
)

private fun LazyListScope.profileItems(
    section: String,
    context: Context,
    profile: AiProfile,
    editable: Boolean,
    onlyEvents: Boolean,
    toggleEvents: () -> Unit,
    edit: ((AiProfile) -> AiProfile?) -> Unit,
) {
    if (section == "变动") {
        if (profile.changes.isEmpty()) item { WorkbenchStatus("暂无档案变动") }
        items(profile.changes.asReversed()) { change ->
            Text("${timeLabel(change.at)} · ${change.source}\n${change.detail()}")
        }
        return
    }
    if (section == "标签") {
        item {
            HorizontalDivider()
            Text("标签（${profile.tags.size}）", style = MaterialTheme.typography.titleSmall)
            if (editable && profile.tags.isNotEmpty()) WorkbenchStatus("点按标签可编辑。")
        }
        if (profile.tags.isEmpty()) item { WorkbenchStatus("暂无标签") }
        items(profile.tags) { tag ->
            Column(Modifier.fillMaxWidth().clickable(enabled = editable, onClickLabel = "编辑标签") {
                val title = "${tag.category} / ${tag.key}"
                showArchiveEdit(
                    context,
                    title,
                    tag.value,
                    AiTools.VALUE_MAX,
                    remove = {
                        confirmAiAction(context, "删除标签", "要从档案中删除标签「$title」吗？", "删除标签") {
                            edit { latest -> latest.takeIf { tag in it.tags }?.copy(tags = latest.tags - tag) }
                        }
                    },
                ) { value ->
                    edit { latest ->
                        latest.takeIf { tag in it.tags }?.copy(tags = latest.tags.map { current ->
                            if (current == tag) current.copy(value = value, updatedAt = System.currentTimeMillis() / 1000)
                            else current
                        })
                    }
                }
            }.padding(vertical = 4.dp)) {
                Text("${tag.category} · ${tag.key}：${tag.value}")
                if (tag.evidence.isNotBlank()) WorkbenchStatus("依据：${tag.evidence}")
            }
        }
        return
    }
    val shownMemories = if (onlyEvents) profile.memories.filter { it.important } else profile.memories
    val memories = AiMemoryIndex.sorted(shownMemories).asReversed()
    item {
        AiHeading("近期记忆") {
            if (profile.memories.isNotEmpty()) {
                Row(Modifier.toggleable(onlyEvents, role = Role.Checkbox, onValueChange = { toggleEvents() })
                    .heightIn(min = 48.dp).padding(start = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(if (onlyEvents) WcxIcons.CircleCheck else WcxIcons.Star, null, Modifier.size(15.dp), AiTint.BLUE.ink)
                    Text(if (onlyEvents) "显示全部记忆" else "只看关键事件", fontSize = 13.sp, color = AiTint.BLUE.ink)
                }
            }
        }
    }
    if (memories.isEmpty()) item {
        AiPanel { AiHint(if (onlyEvents) "暂无关键事件" else "暂无记忆", Modifier.padding(16.dp)) }
    }
    itemsIndexed(memories) { index, memory ->
        AiPanel(first = index == 0, last = index == memories.lastIndex) {
            val accent = if (index < 2 || memory.important) AiTint.BLUE.ink else AiTone.hint.copy(alpha = .6f)
            val line = AiTone.line
            Column(Modifier.fillMaxWidth().clickable(enabled = editable, onClickLabel = "编辑记忆") {
                showArchiveEdit(context, memory.title, memory.detail, AiTools.DETAIL_MAX) { value ->
                    edit { latest ->
                        latest.takeIf { memory in it.memories }?.copy(memories = latest.memories.map { current ->
                            if (current == memory) current.copy(detail = value) else current
                        })
                    }
                }
            }.drawBehind {
                val top = if (index == 0) 29.dp else 16.dp
                val center = Offset(22.dp.toPx(), top.toPx())
                fun segment(start: Float, end: Float) {
                    drawLine(line, Offset(center.x, start), Offset(center.x, end), 1.dp.toPx())
                }
                if (index > 0) segment(0f, center.y - 13.dp.toPx())
                if (index < memories.lastIndex) segment(center.y + 13.dp.toPx(), size.height)
                drawCircle(accent.copy(alpha = .10f), 8.dp.toPx(), center)
                drawCircle(accent, 4.dp.toPx(), center)
            }.padding(start = 40.dp, end = 16.dp, top = if (index == 0) 18.dp else 5.dp,
                bottom = if (index == memories.lastIndex) 22.dp else 17.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    AiHint(memoryTime(memory.occurredAt), Modifier.weight(1f, fill = false))
                    if (memory.important) AiChip("关键事件", AiTint.ORANGE, compact = true)
                }
                Text(memory.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, lineHeight = 23.sp)
                Text(memory.detail, color = AiTone.hint, fontSize = 14.sp, lineHeight = 23.sp)
            }
        }
    }

}

internal fun showArchiveEdit(
    context: Context,
    title: String,
    current: String,
    maxLength: Int? = null,
    allowEmpty: Boolean = false,
    remove: (() -> Unit)? = null,
    save: (String) -> Unit,
) = showComposeDialog(context) {
    var value by remember { mutableStateOf(current) }
    AlertDialogContent(
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text("内容") },
                supportingText = maxLength?.let { { Text("${value.trim().length} / $it") } },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        dismissButton = {
            Row {
                if (remove != null) {
                    TextButton(onClick = {
                        onDismiss()
                        remove()
                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
        confirmButton = {
            Button(
                enabled = (allowEmpty || value.isNotBlank()) && value.trim() != current &&
                    (maxLength == null || value.trim().length <= maxLength),
                onClick = {
                    save(value.trim())
                    onDismiss()
                },
            ) { Text("保存") }
        },
    )
}
