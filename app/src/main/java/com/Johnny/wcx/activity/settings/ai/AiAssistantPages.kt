package com.Johnny.wcx.activity.settings.ai

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.features.ai.AiCueSound
import com.Johnny.wcx.ui.dashboard.WcxIcons
import java.time.LocalDate
import com.Johnny.wcx.features.items.chat.AIReplyAssistant
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.ai.AiDailyReport
import com.Johnny.wcx.ai.AiDailyReportEntry
import com.Johnny.wcx.ai.AiDailyReportState
import com.Johnny.wcx.ai.AiImportantAlert
import com.Johnny.wcx.ai.AiImportantAlerts
import com.Johnny.wcx.ai.AiTool
import com.Johnny.wcx.ai.group.GroupDigestConfig
import com.Johnny.wcx.ai.group.GroupDigestStore
import com.Johnny.wcx.ai.group.GroupWorkReport
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.siwc.SiwcUse
import com.Johnny.wcx.features.items.contacts.AiProfileContactEntries
import com.Johnny.wcx.features.items.ai.GroupDigestEntry
import com.Johnny.wcx.features.items.chat.AiAssistantMenus
import com.Johnny.wcx.features.items.chat.AiToolSettings
import com.Johnny.wcx.features.items.chat.showAiTool
import com.Johnny.wcx.utils.android.copyToClipboard
import com.Johnny.wcx.utils.android.showToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AiAssistantHelp() {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("模型", style = MaterialTheme.typography.titleSmall)
        Text("总览、好友、群聊与总结支持左右滑动。打开「助手设置 → 模型管理」，点击「添加服务」。手动使用与自动运行可分别选择模型；ChatGPT 仅供主动发起的纯文字功能使用。")
        Text("从微信使用", style = MaterialTheme.typography.titleSmall)
        Text("打开「聊天输入栏增强」，长按发送键或加号可查看聊天总结、待办、问答、群纪要、周报和跨会话工具。长按消息可润色、写备注、读图翻译或速读长消息。长按朋友圈可生成评论建议，并选择是否带上图片。")
        Text("总览可查看今日记录、好友事件和群摘要。在好友档案开启自动回复和「记录好友事件」后，新识别的约定会记入总览。")
        Text("开启重要信息提醒后，会从自动回复处理的来信中提取期限、金额和地点，保存在本机。")
        Text("结果与分享", style = MaterialTheme.typography.titleSmall)
        Text("本会话今日总结只取当前聊天今天的消息，和跨会话的每日总结分开。仅单会话工具可把结果填入空白草稿，需自己确认发送。长图可先切换样式预览，再保存或分享。")
        Text("生成与定时", style = MaterialTheme.typography.titleSmall)
        Text("手动工具点击「生成」才会向所选服务发送内容。每日总结、好友档案和群聊摘要的定时运行需要分别开启。关闭总开关会暂停运行并隐藏相关入口。")
    }
}

@Composable
internal fun AiAssistantSettings(
    activity: ComponentActivity,
    enabled: Boolean,
    navigate: (AiPage) -> Unit,
    onEnabled: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        AiPanel {
            AiSwitchLine("启用 AI 助手", enabled, WcxIcons.Sparkles, AiTint.BLUE, onEnabled)
            if (!enabled) AiHint("助手对话与定时已暂停。仍可手动读取模型列表；独立翻译和关键词回复不受此开关控制。",
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
        }
        AiHeading("模型与回复", compact = true)
        AiPanel {
            AiLink("模型管理", WcxIcons.Cpu, "添加服务，为回复、档案、摘要与工具选模型") { navigate(AiPage.MODELS) }
            AiDivider()
            if (enabled) {
                AiLink("回复偏好", WcxIcons.SlidersHorizontal, "思考深度、输出上限、回复随机性", AiTint.PURPLE) {
                    navigate(AiPage.OPTIONS)
                }
            } else {
                AiLink("私聊、群聊与关键词规则", MaterialSymbols.Outlined.Rule_settings) {
                    AIReplyAssistant.showReplyRules(activity)
                }
            }
        }
        if (enabled) {
            AiHeading("入口与提醒", compact = true)
            AiPanel {
                var entry by remember { mutableStateOf(AiToolSettings.entry) }
                var selecting by remember { mutableStateOf(false) }
                Column {
                    AiLink("聊天快捷入口", WcxIcons.MousePointerClick, entry.label) { selecting = true }
                    DropdownMenu(expanded = selecting, onDismissRequest = { selecting = false }) {
                        AiToolSettings.Entry.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                AiToolSettings.entry = option
                                entry = option
                                selecting = false
                            })
                        }
                    }
                }
                AiDivider()
                val count = toolSections.sumOf { it.second.size }
                AiLink("工具管理", WcxIcons.LayoutGrid, trailing = "$count 项", minHeight = 54.5.dp) { navigate(AiPage.TOOLS) }
                AiDivider()
                var groupEntry by remember { mutableStateOf(GroupDigestEntry.entryEnabled) }
                AiSwitchLine("首页总览入口", groupEntry, WcxIcons.PanelsTopLeft) {
                    groupEntry = it
                    GroupDigestEntry.entryEnabled = it
                }
                AiDivider()
                var contactEntry by remember { mutableStateOf(AiProfileContactEntries.entryEnabled) }
                AiSwitchLine("好友资料页标签与记忆", contactEntry, WcxIcons.Tags) {
                    contactEntry = it
                    AiProfileContactEntries.entryEnabled = it
                }
                AiDivider()
                var alerts by remember { mutableStateOf(AiImportantAlerts.enabled) }
                AiSwitchLine("重要信息提醒", alerts, WcxIcons.Bell) { alerts = it; AiImportantAlerts.enabled = it }
                AiDivider()
                var sound by remember { mutableStateOf(AiCueSound.enabled) }
                AiSwitchLine("双击提示音", sound, WcxIcons.Volume2) {
                    sound = it
                    AiCueSound.enabled = it
                    if (it) AiCueSound.preview(AiCueSound.style)
                }
            }
        }
        Spacer(Modifier.height(11.dp))
        AiPanel { AiLink("使用说明", WcxIcons.CircleHelp) { navigate(AiPage.HELP) } }
    }
}

private val toolSections by lazy {
    listOf(
        "聊天输入栏" to AiAssistantMenus.inputTools,
        "长按消息" to AiAssistantMenus.messageTools,
        "朋友圈" to listOf(AiTool.MOMENTS_COMMENT, AiTool.MOMENTS_COPY),
    )
}

@Composable
internal fun AiToolManagement(context: Context) {
    var selected by remember { mutableIntStateOf(0) }
    AiSegments(toolSections.map { it.first }, selected) { selected = it }
    Spacer(Modifier.height(13.dp))
    key(selected) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            AiPanel {
                toolSections[selected].second.forEachIndexed { index, tool ->
                    if (index != 0) AiDivider()
                    var active by remember(tool) { mutableStateOf(AiToolSettings.enabled(tool)) }
                    AiSwitchLine(tool.title, active) { active = it; AiToolSettings.setEnabled(tool, it) }
                    if (tool == AiTool.MOMENTS_COPY && active) {
                        TextButton(onClick = { showAiTool(context, tool) }) { Text("写朋友圈文案") }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiSettingSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange)
    }
}

@Composable
internal fun AiAssistantReports(context: Context, account: String, showSchedule: Boolean) = key(account) {
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var selectedDate by remember(account) { mutableStateOf<String?>(null) }
    var today by remember { mutableStateOf(LocalDate.now()) }
    val report by produceState(AiDailyReportState(), account, revision) {
        while (true) {
            today = LocalDate.now()
            value = withContext(Dispatchers.IO) { AiDailyReport.read(account) }
            delay(2000)
        }
    }
    val recentReports = remember(report.history) { report.recentReports }
    val alerts by produceState(emptyList<AiImportantAlert>(), account, revision) {
        while (true) {
            value = withContext(Dispatchers.IO) { AiImportantAlerts.pending(account) }
            delay(2000)
        }
    }
    var hourText by remember(report.hour) { mutableStateOf(report.hour.toString()) }
    val hour = hourText.toIntOrNull()?.takeIf { it in 0..23 }
    val selection = AiConfig.selection(AiConfig.Purpose.TOOLS)?.takeIf { it.account == account }
    val manualSelection = AiConfig.selection(AiConfig.Purpose.TOOLS, SiwcUse.DAILY_REPORT)?.takeIf { it.account == account }
    val chatGpt = AiConfig.manualRoute(SiwcUse.DAILY_REPORT, account)?.kind == AiConfig.ManualKind.CHATGPT
    fun deleteReport(date: String, entry: AiDailyReportEntry) {
        confirmAiAction(context, "删除每日总结", "删除 $date 的总结记录？", "删除") {
            scope.launch {
                val deleted = withContext(Dispatchers.IO) { AiDailyReport.deleteReport(account, date, entry) }
                if (deleted) {
                    if (selectedDate == date) selectedDate = null
                } else showToast(context, "总结已更新或账号已切换，请刷新后重试")
                revision++
            }
        }
    }
    val scroll = rememberScrollState()
    LaunchedEffect(showSchedule) { if (showSchedule) scroll.scrollTo(0) }
    val todayKey = today.toString()
    val current = report.history[todayKey]
    val earlier = recentReports.filterNot { it.key == todayKey }
    var alertDetail by remember { mutableStateOf<AiImportantAlert?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(bottom = 16.dp)) {
        if (showSchedule) {
            AiPanel {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = hourText,
                        onValueChange = { hourText = it.filter(Char::isDigit).take(2) },
                        label = { Text("定时小时（0–23，本机时间）") },
                        singleLine = true,
                    )
                    val configured = report.bindingId.isNotBlank()
                    if (configured) {
                        Text(if (report.bindingId == selection?.id) "定时已开启 · 每天 ${report.hour}:00" else "定时已暂停，请重新确认所选模型。")
                        TextButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { AiDailyReport.schedule(account, report.hour, "") }
                                revision++
                            }
                        }) { Text("关闭定时") }
                    }
                    TextButton(enabled = hour != null && selection != null, onClick = {
                        val model = selection ?: return@TextButton
                        val scheduledHour = hour ?: return@TextButton
                        confirmAiAction(
                            context, "开启每日总结",
                            "每天 ${scheduledHour}:00 会向 ${model.endpointHost} 发送当天活跃会话的部分近期消息和当天已更新的工作群进度，以生成总结。",
                            "开启",
                        ) {
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) {
                                    AiConfig.selection(AiConfig.Purpose.TOOLS) == model &&
                                        AiDailyReport.schedule(account, scheduledHour, model.id)
                                }
                                if (!saved) showToast(context, "设置保存失败，请检查模型和微信账号")
                                revision++
                            }
                        }
                    }) { Text(if (configured) "更新定时设置" else "开启定时") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        AiPanel {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Text(aiDay(today), fontSize = 18.sp, fontWeight = FontWeight.Bold, lineHeight = 26.sp)
                if (current == null) {
                    Text("今天还没有生成总结。可按需整理今日交流、完成事项和下一步安排。", color = AiTone.hint,
                        fontSize = 14.sp, lineHeight = 23.sp)
                } else {
                    AiHint(timeLabel(current.reportAt))
                    Text(current.text, fontSize = 15.sp, lineHeight = 24.sp)
                    AiShareImageButton(context, account, "每日总结", current.text, todayKey)
                    TextButton(onClick = { deleteReport(todayKey, current) }) { Text("删除总结") }
                }
                if (report.lastError.isNotBlank()) Text(report.lastError, color = MaterialTheme.colorScheme.error)
                if (chatGpt) AiHint("ChatGPT 仅整理你提供的文字；结果不会写入每日总结历史。")
                else if (manualSelection == null) AiHint("请在「模型管理 → 手动使用」选择即时每日总结模型。")
                AiAction(when {
                    chatGpt -> "用 ChatGPT 生成今日总结"
                    current == null -> "生成今天的总结"
                    else -> "重新生成今天的总结"
                }, Modifier.fillMaxWidth(), enabled = chatGpt || manualSelection != null) {
                    showAiTool(context, AiTool.DAILY_REPORT, expectedAccount = account, onResult = { revision++ })
                }
            }
        }
        if (alerts.isNotEmpty()) {
            AiHeading("重要提醒")
            AiPanel {
                alerts.take(15).forEachIndexed { index, alert ->
                    if (index > 0) AiDivider()
                    AiLink(alert.text, WcxIcons.MapPin, "来自${alert.name}",
                        AiTint.ORANGE, minHeight = 76.dp) { alertDetail = alert }
                }
            }
        }
        AiHeading("历史总结")
        AiPanel {
            if (earlier.isEmpty()) AiHint("暂无历史总结", Modifier.padding(18.dp))
            earlier.forEachIndexed { index, (date, entry) ->
                if (index > 0) AiDivider()
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        AiLink(runCatching { aiDay(LocalDate.parse(date)) }.getOrDefault(date),
                            WcxIcons.NotebookText, minHeight = 64.dp) { selectedDate = date }
                    }
                    TextButton(onClick = { deleteReport(date, entry) }) {
                        Text("删除", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    alertDetail?.takeIf { it in alerts }?.let { alert ->
        AlertDialog(onDismissRequest = { alertDetail = null }, title = { Text("来自${alert.name}") },
            text = { Text(alert.text) }, confirmButton = {
                TextButton(onClick = { alertDetail = null }) { Text("关闭") }
            }, dismissButton = {
                TextButton(onClick = {
                    confirmAiAction(context, "清空提醒", "确认清空本地的全部重要提醒？", "清空") {
                        scope.launch {
                            withContext(Dispatchers.IO) { AiImportantAlerts.clear(account) }
                            alertDetail = null
                            revision++
                        }
                    }
                }) { Text("清空提醒") }
            })
    }
    recentReports.firstOrNull { it.key == selectedDate }?.let { (date, entry) ->
        AlertDialog(
            onDismissRequest = { selectedDate = null },
            title = { Text(date) },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(timeLabel(entry.reportAt))
                    Text(entry.text)
                    AiShareImageButton(context, account, "每日总结", entry.text, date)
                }
            },
            confirmButton = { TextButton(onClick = { selectedDate = null }) { Text("关闭") } },
            dismissButton = { TextButton(onClick = { deleteReport(date, entry) }) { Text("删除") } },
        )
    }
}

@Composable
internal fun AiWorkGroupSettings(context: Context, account: String, group: GroupDigestConfig) {
    val scope = rememberCoroutineScope()
    var goal by remember(group.groupId, group.workGoal) { mutableStateOf(group.workGoal) }
    HorizontalDivider()
    Text("工作群", style = MaterialTheme.typography.titleSmall)
    AiSettingSwitch("作为工作群跟踪", group.workGroup) { enabled ->
        scope.launch {
            withContext(Dispatchers.IO) { GroupDigestStore.update(group.groupId, account) { it.copy(workGroup = enabled) } }
        }
    }
    if (group.workGroup) {
        WorkbenchStatus("群摘要会从同一批消息提取任务和进度，并随摘要保存快照。")
        OutlinedTextField(goal, { goal = it.take(300) }, label = { Text("工作目标") })
        Row {
            TextButton(enabled = goal != group.workGoal, onClick = {
                val target = goal.trim()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        GroupDigestStore.update(group.groupId, account) {
                            if (it.workGoal == target) it else it.copy(
                                workGoal = target, workProgress = "", workProgressAt = 0, workDetails = null,
                            )
                        }
                    }
                }
            }) { Text("保存目标") }
            TextButton(enabled = AiToolSettings.enabled(AiTool.WORK_PROGRESS), onClick = {
                showAiTool(context, AiTool.WORK_PROGRESS, talker = group.groupId, workGroup = group, expectedAccount = account)
            }) { Text("更新进度") }
        }
        if (group.workProgressText.isNotBlank()) {
            if (group.workProgressAt > 0) WorkbenchStatus("更新于 ${timeLabel(group.workProgressAt)}")
            Text(group.workProgressText)
        }
        WorkGroupReportButton(context, account, group)
    }
}

@Composable
internal fun WorkGroupReportButton(context: Context, account: String, group: GroupDigestConfig) {
    val scope = rememberCoroutineScope()
    var report by remember(group.recordId) { mutableStateOf<String?>(null) }
    var loading by remember(group.recordId) { mutableStateOf(false) }
    var errorMessage by remember(group.recordId) { mutableStateOf("") }
    val purpose = AiConfig.Purpose.GROUP_DIGEST

    TextButton(enabled = !loading && group.digests.isNotEmpty(), onClick = {
        loading = true
        errorMessage = ""
        scope.launch {
            try {
                val source = withContext(Dispatchers.IO) { GroupWorkReport.prepare(group.groupId, account) }
                if (source.cachedText != null) {
                    report = source.cachedText
                } else {
                    val model = checkNotNull(AiConfig.selection(purpose)?.takeIf { it.account == account }) {
                        "请先选择群摘要模型"
                    }
                    confirmAiAction(
                        context, "生成项目汇报",
                        "将此工作群最近 ${source.count} 条已保存的摘要发送给 ${model.displayName()}。",
                        "生成汇报",
                    ) {
                        loading = true
                        scope.launch {
                            try {
                                report = withContext(Dispatchers.IO) {
                                    val binding = checkNotNull(AiConfig.capture(purpose)?.takeIf {
                                        it.id == model.id && it.account == account
                                    }) { "模型或微信账号已变化，请重新确认" }
                                    GroupWorkReport.generate(source, binding)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                errorMessage = e.message ?: "生成项目汇报失败"
                            } finally {
                                loading = false
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorMessage = e.message ?: "读取项目汇报失败"
            } finally {
                loading = false
            }
        }
    }) { Text(if (loading) "正在整理汇报…" else "项目汇报") }
    if (group.digests.isEmpty()) WorkbenchStatus("生成群摘要后可查看项目汇报。")
    if (errorMessage.isNotBlank()) WorkbenchStatus(errorMessage)
    report?.takeIf { AiConfig.isMasterEnabled && AiConfig.account() == account }?.let { text ->
        AlertDialog(
            onDismissRequest = { report = null },
            title = { Text("项目汇报") },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    Text(text)
                    AiShareImageButton(context, account, "项目汇报", text)
                }
            },
            dismissButton = { TextButton(onClick = { report = null }) { Text("关闭") } },
            confirmButton = {
                TextButton(onClick = {
                    if (AiConfig.isMasterEnabled && AiConfig.account() == account) copyToClipboard(context, text)
                }) { Text("复制") }
            },
        )
    }
}
