package com.Johnny.wcx.activity.settings.ai

import android.content.Context
import android.os.Build
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.WcxIcons
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.*
import com.Johnny.wcx.features.items.chat.AIReplyAssistant
import com.Johnny.wcx.ai.AiProfileSummary
import com.Johnny.wcx.ai.AiProfileInitializer
import com.Johnny.wcx.ai.AiProfileStore
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.features.ai.AiConfig.Purpose
import com.Johnny.wcx.features.api.core.models.IWeContact
import com.Johnny.wcx.features.items.chat.ReplyProfiles
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.SingleContactSelector
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.android.showToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

internal enum class AiPage(val title: String, val icon: ImageVector? = null) {
    OVERVIEW("总览", WcxIcons.LayoutGrid),
    FRIENDS("好友", WcxIcons.Contact),
    GROUPS("群聊", WcxIcons.MessagesSquare),
    REPLIES("智能回复"),
    REPORTS("总结", WcxIcons.NotebookText),
    SETTINGS("助手设置"), MODELS("模型管理"), TOOLS("工具管理"), OPTIONS("回复偏好"), HELP("使用说明"),
    AUTO_FRIENDS("已开启档案自动回复的好友"), FRIEND("好友档案"), GROUP("群聊摘要"), EVENTS("好友动态"),
}

internal fun AiWorkbenchDialog(activity: ComponentActivity) = showComposeDialog(activity) {
    var enabled by remember { mutableStateOf(AiConfig.isMasterEnabled) }
    val pages = remember { mutableStateListOf(if (enabled) AiPage.OVERVIEW else AiPage.SETTINGS) }
    val tabs = remember { AiPage.entries.filter { it.icon != null } }
    val pager = key(enabled) { rememberPagerState(pageCount = { tabs.size }) }
    val scope = rememberCoroutineScope()
    // Detail routes stay on the existing stack; swipes change only the root tab.
    val page = if (pages.size == 1 && pages.first().icon != null) tabs[pager.settledPage] else pages.last()
    var friend by remember { mutableStateOf<IWeContact?>(null) }
    var events by remember { mutableStateOf<AiProfileSummary?>(null) }
    var groupId by remember { mutableStateOf<String?>(null) }
    val originalAccount by produceState<String?>(null) {
        while (value == null) {
            value = withContext(Dispatchers.IO) { AiProfileStore.accountId() }
            if (value == null) delay(1000)
        }
    }
    val account = originalAccount
    var accountChanged by remember { mutableStateOf(false) }
    if (account != null) {
        LaunchedEffect(account) {
            withContext(Dispatchers.IO) { AiProfileInitializer.recoverInterrupted(account) }
            while (withContext(Dispatchers.IO) { AiProfileStore.accountId() } == account) delay(1000)
            accountChanged = true
        }
    }

    fun navigate(next: AiPage) { if (next != pages.last()) pages.add(next) }
    fun back() {
        if (accountChanged || pages.size == 1) onDismiss() else pages.removeAt(pages.lastIndex)
    }
    fun selectFriend(selected: IWeContact?) {
        friend = selected
        if (selected == null) {
            back()
            if (pages.last() == AiPage.EVENTS) back()
        } else navigate(AiPage.FRIEND)
    }
    fun selectGroup(id: String?) {
        groupId = id
        if (id == null) back() else navigate(AiPage.GROUP)
    }

    val handleBack by rememberUpdatedState { back() }
    DisposableEffect(dialog) {
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.setOnKeyListener { _, code, event ->
            if (code != KeyEvent.KEYCODE_BACK) false else {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleBack()
                true
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val callback = android.window.OnBackInvokedCallback { handleBack() }
            val dispatcher = dialog.onBackInvokedDispatcher
            dispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
            onDispose { dispatcher.unregisterOnBackInvokedCallback(callback) }
        } else onDispose { dialog.setOnKeyListener(null) }
    }

    val main = page.icon != null && enabled && !accountChanged
    var reportSchedule by remember(page) { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = AiTone.backdrop, contentColor = AiTone.ink) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            WorkbenchHeader(page, main, pages.size > 1, accountChanged, ::back, ::navigate) {
                reportSchedule = !reportSchedule
            }
            val fullWidth = !accountChanged && account != null && (page == AiPage.FRIEND || page == AiPage.GROUP)
            Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = if (fullWidth) 0.dp else 16.dp)) {
                when {
                    accountChanged -> WorkbenchStatus("微信账号已切换，请关闭后重新打开 AI 助手。")
                    page == AiPage.SETTINGS -> AiAssistantSettings(activity, enabled, ::navigate) { next ->
                        AiConfig.setMasterEnabled(next)
                        enabled = next
                        friend = null
                        groupId = null
                        events = null
                        pages.clear()
                        if (next) pages.add(AiPage.OVERVIEW)
                        pages.add(AiPage.SETTINGS)
                    }
                    page == AiPage.MODELS -> AIReplyAssistant.Models(activity, account)
                    page == AiPage.HELP -> AiAssistantHelp()
                    !enabled -> WorkbenchStatus("请先启用 AI 助手。")
                    page == AiPage.OPTIONS -> Column(Modifier.verticalScroll(rememberScrollState())) {
                        AiPanel {
                            AiLink("智能回复", WcxIcons.MessagesSquare, "手动回复、自动回复与关键词规则") {
                                navigate(AiPage.REPLIES)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        AiSection("回复参数与提示音") { AiWorkbenchSettings() }
                    }
                    page == AiPage.TOOLS -> AiToolManagement(activity)
                    page == AiPage.REPLIES -> AIReplyAssistant.Replies(activity,
                        models = { navigate(AiPage.MODELS) }, friends = { navigate(AiPage.AUTO_FRIENDS) })
                    account == null -> WorkbenchStatus("等待当前微信账号的消息库就绪…")
                    main -> HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { index ->
                        Column(Modifier.fillMaxSize()) {
                            when (tabs[index]) {
                                AiPage.OVERVIEW -> AiOverviewSections(activity, account,
                                    onFriend = { events = it; navigate(AiPage.EVENTS) },
                                    onGroup = { selectGroup(it.groupId) })
                                AiPage.FRIENDS -> FriendArchivePane(activity, account, null, false, ::selectFriend)
                                AiPage.GROUPS -> GroupDigestPane(activity, account, null, ::selectGroup)
                                AiPage.REPORTS -> AiAssistantReports(activity, account, reportSchedule)
                                else -> Unit
                            }
                        }
                    }
                    else -> key(account, page) {
                        when (page) {
                            AiPage.EVENTS -> events?.let { profile ->
                                AiRow(profile.overviewName(), MaterialSymbols.Outlined.Person, "查看好友档案") {
                                    selectFriend(ArchiveContact(profile.wxId, profile.nickname, profile.remark, profile.avatarUrl))
                                }
                                AiOverviewFriendHistory(activity, account, profile)
                            }
                            AiPage.AUTO_FRIENDS, AiPage.FRIEND ->
                                FriendArchivePane(activity, account, if (page == AiPage.FRIEND) friend else null,
                                    AiPage.AUTO_FRIENDS in pages, ::selectFriend)
                            AiPage.GROUP -> GroupDigestPane(activity, account, groupId, ::selectGroup)
                            else -> Unit
                        }
                    }
                }
            }
            if (main && account != null) {
                HorizontalDivider(color = AiTone.line)
                Row(Modifier.fillMaxWidth().background(AiTone.panel).selectableGroup().padding(horizontal = 8.dp)) {
                    tabs.forEachIndexed { index, item ->
                        val icon = item.icon ?: return@forEachIndexed
                        val selected = index == pager.targetPage
                        val tint = if (selected) AiTint.BLUE.ink else AiTone.hint
                        Column(Modifier.weight(1f).selectable(selected, role = Role.Tab, onClick = {
                            scope.launch { pager.animateScrollToPage(index) }
                        })
                            .heightIn(min = 62.dp).padding(vertical = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(icon, null, Modifier.size(22.dp), tint)
                            Spacer(Modifier.height(4.dp))
                            Text(item.title, fontSize = 12.sp, lineHeight = 17.sp, color = tint,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkbenchHeader(
    page: AiPage, main: Boolean, nested: Boolean, accountChanged: Boolean, back: () -> Unit,
    navigate: (AiPage) -> Unit, schedule: () -> Unit,
) {
    val overview = page == AiPage.OVERVIEW
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 6.dp).heightIn(min = 57.dp),
        verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) {
            if (overview && !accountChanged) {
                val gradient = if (AiTone.themed) listOf(AiTone.accent, AiTone.accent) else
                    listOf(Color(0xFF699DFF), Color(0xFF2157E8))
                Box(Modifier.size(36.dp).background(Brush.linearGradient(gradient), RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center) {
                    Icon(WcxIcons.Sparkles, "关闭 AI 助手", Modifier.size(23.dp), AiTone.onAccent)
                }
            } else {
                Icon(WcxIcons.ChevronLeft, if (nested) "返回" else "关闭", Modifier.size(22.dp))
            }
        }
        val label = when (page) {
            AiPage.OVERVIEW -> "AI 助手"
            AiPage.REPORTS -> "每日总结"
            else -> page.title
        }
        Text(label, Modifier.weight(1f).padding(start = if (overview) 6.dp else 0.dp),
            fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
        if (!accountChanged) when {
            page == AiPage.REPORTS -> IconButton(onClick = schedule) {
                Icon(WcxIcons.Clock3, "每日总结定时设置")
            }
            page == AiPage.FRIEND || page == AiPage.GROUP -> {
                var menu by remember(page) { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(WcxIcons.Ellipsis, "更多") }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        listOf(AiPage.SETTINGS, AiPage.REPLIES).forEach { target ->
                            DropdownMenuItem(text = { Text(target.title) },
                                onClick = { menu = false; navigate(target) })
                        }
                    }
                }
            }
            main -> IconButton(onClick = { navigate(AiPage.SETTINGS) }) {
                Icon(WcxIcons.Settings, "助手设置", Modifier.size(22.dp))
            }
        }
    }
}

@Composable
internal fun AiSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), content = content)
        }
    }
}

@Composable
internal fun AiRow(label: String, icon: ImageVector, summary: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 54.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (summary != null) Text(summary, color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
        Icon(MaterialSymbols.Outlined.Chevron_right, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun AiProviderChoice(purpose: Purpose, revision: Int, onSelection: (ReplyProfiles.Provider?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val profiles = remember(revision) { ReplyProfiles.read() }
    val selected = remember(revision) { profiles.providers.firstOrNull { it.id == AiConfig.providerId(purpose) } }
    Column {
        TextButton(onClick = { expanded = true }, enabled = profiles.providers.isNotEmpty()) {
            Text(selected?.let { "模型：${it.displayName()}" } ?: "选择模型配置")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            (listOf(null) + profiles.providers).forEach { provider ->
                DropdownMenuItem(
                    text = { Text(provider?.displayName() ?: "清除选择") },
                    onClick = {
                        expanded = false
                        onSelection(provider)
                    },
                )
            }
        }
        when {
            profiles.damaged -> Text("模型配置无法读取，请检查服务配置。")
            profiles.providers.isEmpty() -> Text("请先新增模型配置。")
            selected == null -> Text("请选择用于此功能的模型配置。")
            !AiConfig.isConfigured(purpose) -> Text("当前模型配置缺少所需信息，请检查服务配置。")
        }
    }
}

internal fun changeAiProvider(
    context: Context,
    account: String,
    purpose: Purpose,
    provider: ReplyProfiles.Provider?,
    onChanged: () -> Unit,
) {
    val id = provider?.id.orEmpty()
    val updated = runCatching {
        AiConfig.chooseProvider(purpose, id, expectedAccount = account)
    }.getOrDefault(false)
    if (updated) onChanged()
    else showToast(context, "模型配置或微信账号已变化，请重新打开工作台。")
}

private fun ReplyProfiles.Provider.displayName() = "$name · $model"

internal fun AiConfig.Selection.displayName() = "$providerName · $model（$endpointHost）"

internal const val MEDIA_PLACEHOLDERS = "图片、语音等以占位文字表示"

internal fun chooseAiContact(
    context: Context,
    title: String,
    selectedId: String?,
    load: () -> List<IWeContact>,
    onSelection: (IWeContact) -> Unit,
) = showComposeDialog(context) {
    var failed by remember { mutableStateOf(false) }
    val contacts by produceState<List<IWeContact>?>(null) {
        val loaded = withContext(Dispatchers.IO) { runCatching(load) }
        failed = loaded.isFailure
        value = loaded.getOrNull()
    }
    val options = contacts
    if (!options.isNullOrEmpty()) {
        SingleContactSelector(title, options, selectedId?.takeIf { id -> options.any { it.wxId == id } }, onDismiss) { id ->
            options.firstOrNull { it.wxId == id }?.let(onSelection)
            onDismiss()
        }
    } else {
        AlertDialogContent(
            title = { Text(title) },
            text = { Text(if (failed || options != null) "未读取到会话，请确认微信已登录后重试。" else "正在读取会话…") },
            confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
        )
    }
}

internal fun confirmAiAction(
    context: Context,
    title: String,
    description: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
) = showComposeDialog(context) {
    AlertDialogContent(
        title = { Text(title) },
        text = { Text(description) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        confirmButton = {
            Button(onClick = {
                onConfirm()
                onDismiss()
            }) { Text(confirmLabel) }
        },
    )
}

@Composable
internal fun WorkbenchStatus(message: String) {
    Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun timeLabel(ms: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
    .format(Date(ms))
