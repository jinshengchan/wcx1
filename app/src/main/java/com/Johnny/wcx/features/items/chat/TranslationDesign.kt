package com.Johnny.wcx.features.items.chat

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.Johnny.wcx.features.items.chat.TranslateSupport.Engine
import com.Johnny.wcx.features.items.chat.TranslateSupport.Lang
import com.Johnny.wcx.ui.dashboard.*
import com.Johnny.wcx.ui.panel.showPanelDialog
import com.Johnny.wcx.ui.utils.LifecycleOwnerProvider
import com.Johnny.wcx.ui.utils.theme.ModuleTheme
import com.Johnny.wcx.ui.utils.theme.ThemeSettings
import com.Johnny.wcx.utils.android.baseActivity

internal enum class TranslationPanelPhase { Ready, Loading, Result, Error, Stale }

/** One ComponentDialog for the whole flow. The picker never starts a second window. */
internal fun showTranslationBottomSheet(context: Context, content: @Composable (dismiss: () -> Unit) -> Unit) =
    showTranslationSurface(context, fullScreen = false, content = content)

internal fun showTranslationSurface(
    context: Context, fullScreen: Boolean, content: @Composable (dismiss: () -> Unit) -> Unit,
) {
    val activity = context.baseActivity
    if (activity?.isFinishing == true || activity?.isDestroyed == true) return
    showPanelDialog(context, fullScreen = fullScreen) {
        DisposableEffect(activity) {
            val lifecycle = activity?.let { LifecycleOwnerProvider.getOrCreate(it).lifecycle }
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_DESTROY) dismiss()
            }
            lifecycle?.addObserver(observer)
            onDispose { lifecycle?.removeObserver(observer) }
        }
        ModuleTheme {
            CompositionLocalProvider(LocalDashboardCustomColors provides ThemeSettings.customColor) {
                if (fullScreen) content(::dismiss)
                else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    // A short confirmation occupies less than the panel host's available height.
                    Spacer(Modifier.matchParentSize().clickable(indication = null, interactionSource = null, onClick = ::dismiss)
                        .clearAndSetSemantics { })
                    content(::dismiss)
                }
            }
        }
    }
}

@Composable
internal fun TranslationPanel(
    original: String,
    language: Lang,
    engineLabel: String,
    engineHost: String,
    phase: TranslationPanelPhase,
    translated: String?,
    feedback: String?,
    draft: Boolean,
    onLanguageChange: (Lang) -> Unit,
    onTranslate: () -> Unit,
    onPrimaryResult: () -> Unit,
    onDismiss: () -> Unit,
    canReloadDraft: Boolean = false,
) {
    val stale = phase == TranslationPanelPhase.Stale
    val result = phase == TranslationPanelPhase.Result
    val loading = phase == TranslationPanelPhase.Loading
    var choosing by remember(original, draft, stale) { mutableStateOf(false) }
    var expanded by remember(original, language, result) { mutableStateOf(false) }
    if (choosing) {
        LanguagePicker(language, temporary = true, onClose = { choosing = false }) {
            choosing = false
            if (it != language) onLanguageChange(it)
        }
        return
    }

    val title = if (draft) "草稿译文预览" else "消息翻译"
    val subtitle = if (draft) "确认后只替换输入框，不会发送" else "保留原消息，只查看或复制译文"
    val icon = if (draft) WcxIcons.NotebookPen else WcxIcons.Globe
    TranslationSheet(title, subtitle, icon, onDismiss) {
        if (stale) {
            // Never show old content in a different account/conversation or apply an outdated translation.
            Notice(feedback?.takeIf { it.isNotBlank() } ?: if (draft) "草稿已改动，译文未写入。" else "会话已变化，请重新打开翻译。")
            if (draft && canReloadDraft) {
                // Refresh the local preview only. The new text must go through Ready and confirmation again.
                Actions("继续编辑", onDismiss, "查看新草稿", true, onTranslate)
            } else {
                Actions(null, onDismiss, "关闭", true, onDismiss)
            }
            return@TranslationSheet
        }

        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Dashboard.card)
                .border(1.dp, Dashboard.line, RoundedCornerShape(12.dp)).clickable(role = Role.Button) { choosing = true }
                .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(WcxIcons.Globe, null, Modifier.size(17.dp), tint = Dashboard.active)
            Text("本次目标语言", Modifier.weight(1f), color = Dashboard.ink, fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
            Text(language.label, color = Dashboard.active, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 0.sp)
            Icon(WcxIcons.ChevronRight, null, Modifier.size(16.dp), tint = Dashboard.active)
        }
        if (result && !draft) {
            Box(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { expanded = !expanded }.padding(horizontal = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(if (expanded) "收起原文" else "展开原文", color = Dashboard.active, fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp, letterSpacing = 0.sp)
            }
        } else {
            Spacer(Modifier.height(9.dp))
        }
        if (draft || !result || expanded) {
            TextBlock(if (draft) "当前草稿" else "原文", original)
            Spacer(Modifier.height(8.dp))
        }
        if (result) {
            TextBlock("译文 · ${language.label}", translated.orEmpty(), output = true)
            if (!draft) {
                Text("翻译服务：$engineLabel", Modifier.padding(top = 8.dp), color = Dashboard.muted,
                    fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.sp)
            }
            if (!feedback.isNullOrBlank()) Notice(feedback, warning = false)
            Actions(
                if (draft) "继续编辑" else "关闭", onDismiss,
                if (draft) "替换到输入框" else "复制译文", !translated.isNullOrBlank(), onPrimaryResult,
            )
        } else {
            val configured = engineLabel.isNotBlank() && engineHost.isNotBlank()
            if (!feedback.isNullOrBlank()) Notice(feedback)
            else if (phase == TranslationPanelPhase.Error) Notice("暂时没能完成翻译，原文未改动。可以重试。")
            if (configured) {
                Column(
                    Modifier.fillMaxWidth().background(
                        if (Dashboard.themed) Dashboard.pill else Color(0xFFEDF3FD), RoundedCornerShape(10.dp),
                    ).padding(horizontal = 11.dp, vertical = 8.dp),
                ) {
                    val tint = if (Dashboard.themed) Dashboard.onPill else Color(0xFF38517A)
                    Text("确认翻译后才会发送原文给所选服务", color = tint, fontSize = 12.sp, lineHeight = 18.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
                    Text("$engineLabel · $engineHost", color = tint, fontSize = 12.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
                }
            } else {
                Notice("未能确认翻译服务地址，请检查设置后再试。")
            }
            val label = when (phase) {
                TranslationPanelPhase.Loading -> "正在翻译…"
                TranslationPanelPhase.Error -> "重试"
                else -> "确认翻译"
            }
            Actions(if (draft) "继续编辑" else "关闭", onDismiss, label, configured && !loading && original.isNotBlank(), onTranslate)
        }
    }
}

@Composable
private fun TextBlock(label: String, value: String, output: Boolean = false) {
    val shape = RoundedCornerShape(12.dp)
    val fill = when {
        output -> if (Dashboard.themed) Dashboard.pill else Color(0xFFE9F0FF)
        Dashboard.themed -> Dashboard.track
        else -> Color(0xFFEEF3FA)
    }
    val fg = if (output && Dashboard.themed) Dashboard.onPill else Dashboard.ink
    val hint = if (!output) Dashboard.muted else if (Dashboard.themed) Dashboard.onPill else Color(0xFF35568F)
    Column(Modifier.fillMaxWidth().background(fill, shape).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, color = hint, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        key(value) {
            Text(
                value, Modifier.heightIn(max = if (output) 200.dp else 132.dp).verticalScroll(rememberScrollState()),
                color = fg, fontWeight = if (output) FontWeight.SemiBold else FontWeight.Normal,
                fontSize = 14.sp, lineHeight = 22.sp, letterSpacing = 0.sp,
            )
        }
    }
}

@Composable
private fun Notice(text: String, warning: Boolean = true) {
    val fill = if (!warning) Dashboard.pill else if (Dashboard.dark) Color(0xFF433415) else Color(0xFFFFF6E0)
    val tint = if (!warning) Dashboard.onPill else if (Dashboard.dark) Color(0xFFFFDA93) else Color(0xFF825409)
    Text(
        text, Modifier.fillMaxWidth().padding(vertical = 6.dp).background(fill, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = tint, fontSize = 12.sp, lineHeight = 18.sp, letterSpacing = 0.sp,
    )
}

@Composable
private fun Actions(
    secondary: String?, onDismiss: () -> Unit,
    primary: String, enabled: Boolean, onAction: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.fillMaxWidth().padding(top = 11.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (secondary != null) {
            Box(
                Modifier.clip(shape).background(Dashboard.card).border(1.dp, Dashboard.line, shape)
                    .clickable(role = Role.Button, onClick = onDismiss).heightIn(min = 48.dp).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(secondary, color = Dashboard.muted, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, letterSpacing = 0.sp)
            }
        }
        Box(
            Modifier.weight(1f).clip(shape).background(if (enabled) Dashboard.active else Dashboard.track)
                .clickable(enabled = enabled, role = Role.Button) { if (enabled) onAction() }
                .heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            contentAlignment = Alignment.Center,
        ) {
            val tint = if (!enabled) Dashboard.muted else if (Dashboard.themed) MaterialTheme.colorScheme.onPrimary else Color.White
            Text(primary, color = tint, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                lineHeight = 18.sp, letterSpacing = 0.sp, textAlign = TextAlign.Center)
        }
    }
}

private enum class TranslationSetting { Service, Message, Draft }

@Composable
internal fun TranslationSettingsPanel(
    engine: Engine,
    messageEnabled: Boolean,
    draftEnabled: Boolean,
    messageLang: Lang,
    draftLang: Lang,
    onEngineChange: (Engine) -> Unit,
    onMessageEnabled: (Boolean) -> Unit,
    onDraftEnabled: (Boolean) -> Unit,
    onMessageLangChange: (Lang) -> Unit,
    onDraftLangChange: (Lang) -> Unit,
    onDismiss: () -> Unit,
) {
    var picker by remember { mutableStateOf<TranslationSetting?>(null) }
    val close = { picker = null }
    BackHandler { if (picker != null) close() else onDismiss() }
    Box(Modifier.fillMaxSize().background(Dashboard.canvas), contentAlignment = Alignment.BottomCenter) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
            .then(if (picker == null) Modifier else Modifier.clearAndSetSemantics { })) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(WcxIcons.ChevronLeft, "返回", Modifier.size(20.dp), tint = Dashboard.ink)
                }
                Text("聊天设置", color = Dashboard.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
            DashboardDivider(0.dp)
            Column(
                Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                    .verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 20.dp)
                    .semantics { paneTitle = "翻译设置" },
            ) {
                Text("翻译设置", Modifier.padding(horizontal = 8.dp).semantics { heading() },
                    color = Dashboard.ink, fontWeight = FontWeight.Bold, fontSize = 25.sp, lineHeight = 31.sp)
                Text("两项功能共用服务，目标语言可分别设置", Modifier.padding(start = 8.dp, end = 8.dp, top = 3.dp, bottom = 12.dp),
                    color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp)
                SettingsSection("共用翻译服务") {
                    SettingRow("翻译服务", "两项功能使用相同服务", WcxIcons.Globe, value = engine.displayLabel) {
                        picker = TranslationSetting.Service
                    }
                }
                SettingsSection("消息翻译") {
                    SettingRow("消息翻译", "长按文字或引用消息 → 翻译", WcxIcons.MessagesSquare,
                        checked = messageEnabled, onToggle = onMessageEnabled)
                    DashboardDivider(49.dp)
                    SettingRow("默认目标语言", "只用于收到的消息", WcxIcons.Globe, value = messageLang.label) {
                        picker = TranslationSetting.Message
                    }
                }
                SettingsSection("边写边译") {
                    SettingRow("边写边译", "翻译草稿，不会自动发送", WcxIcons.NotebookPen, Tile.Purple,
                        checked = draftEnabled, onToggle = onDraftEnabled)
                    DashboardDivider(49.dp)
                    SettingRow("默认目标语言", "只用于输入框草稿", WcxIcons.Globe, Tile.Purple, value = draftLang.label) {
                        picker = TranslationSetting.Draft
                    }
                }
                Text(
                    "入口：开启「聊天输入栏增强」后，长按发送键或加号。仅打开设置不会发送文字。",
                    Modifier.padding(start = 2.dp, end = 2.dp, top = 11.dp),
                    color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp, letterSpacing = 0.sp,
                )
            }
        }
        if (picker != null) {
            Box(
                Modifier.matchParentSize().background(Color(0xFF172235).copy(alpha = .24f))
                    .clickable(indication = null, interactionSource = null, onClick = close).clearAndSetSemantics { },
            )
            Box(Modifier.fillMaxWidth().fillMaxHeight(.72f), contentAlignment = Alignment.BottomCenter) {
                when (picker) {
                    TranslationSetting.Service -> TranslationSheet("共用翻译服务", "仅保存选择，不会立即发送文字", WcxIcons.Globe, close) {
                        Choices(Engine.entries, engine, { it.displayLabel }) {
                            close()
                            if (engine != it) onEngineChange(it)
                        }
                        Text("AI 工具模型沿用 AI 助手的工具模型配置。", Modifier.padding(top = 8.dp),
                            color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
                    }
                    TranslationSetting.Message -> LanguagePicker(messageLang, false, close) {
                        close()
                        if (messageLang != it) onMessageLangChange(it)
                    }
                    TranslationSetting.Draft -> LanguagePicker(draftLang, false, close) {
                        close()
                        if (draftLang != it) onDraftLangChange(it)
                    }
                    null -> Unit
                }
            }
        }
    }
}

private val Engine.displayLabel: String get() = if (this == Engine.AI) "AI 工具模型" else label

@Composable
private fun SettingsSection(label: String, content: @Composable ColumnScope.() -> Unit) {
    Text(label, Modifier.padding(start = 2.dp, top = 11.dp, bottom = 7.dp).semantics { heading() },
        color = Dashboard.ink, fontWeight = FontWeight.Bold, fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Dashboard.card), content = content)
}

@Composable
private fun SettingRow(
    title: String,
    summary: String,
    icon: ImageVector,
    tile: Tile = Tile.Blue,
    checked: Boolean? = null,
    onToggle: ((Boolean) -> Unit)? = null,
    value: String? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick))
            .heightIn(min = 57.dp).padding(horizontal = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DashboardTile(icon, tile, 29.dp, 16.dp)
        Column(Modifier.weight(1f).padding(vertical = 7.dp)) {
            Text(title, color = Dashboard.ink, fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
            Text(summary, Modifier.padding(top = 2.dp), color = Dashboard.muted,
                fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.sp)
        }
        if (checked != null && onToggle != null) {
            DashboardSwitch(title, checked, onChange = onToggle)
        } else if (value != null) {
            Text(value, Modifier.widthIn(max = 108.dp), color = Dashboard.muted,
                fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
            Icon(WcxIcons.ChevronRight, null, Modifier.size(16.dp), tint = Dashboard.muted)
        }
    }
}

@Composable
private fun LanguagePicker(language: Lang, temporary: Boolean, onClose: () -> Unit, onChoose: (Lang) -> Unit) {
    TranslationSheet(
        if (temporary) "本次目标语言" else "默认目标语言",
        if (temporary) "仅用于这次翻译，不改默认设置" else "仅保存到当前功能",
        WcxIcons.Globe, onClose,
    ) {
        Choices(Lang.entries, language, { it.label }, onChoose)
    }
}

@Composable
private fun <T> Choices(options: List<T>, current: T, label: (T) -> String, onChoose: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().selectableGroup()) {
        options.forEach { option ->
            val selected = current == option
            val tint = if (selected) Dashboard.onPill else Dashboard.ink
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (selected) Dashboard.pill else Color.Transparent)
                    .selectable(selected, role = Role.RadioButton) { onChoose(option) }
                    .heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label(option), Modifier.weight(1f), color = tint, fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp, lineHeight = 18.sp, letterSpacing = 0.sp)
                if (selected) Icon(WcxIcons.CircleCheck, null, Modifier.size(17.dp), tint = tint)
            }
        }
    }
}

@Composable
private fun TranslationSheet(
    title: String, subtitle: String, icon: ImageVector, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onClose)
    Surface(
        modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().semantics { paneTitle = title },
        shape = RoundedCornerShape(topStart = 23.dp, topEnd = 23.dp),
        color = if (Dashboard.themed) Dashboard.canvas else Color(0xFFF9FBFF),
        contentColor = Dashboard.ink,
    ) {
        Column(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .verticalScroll(rememberScrollState()).padding(start = 15.dp, end = 15.dp, bottom = 12.dp),
        ) {
            Spacer(Modifier.align(Alignment.CenterHorizontally).padding(top = 7.dp, bottom = 3.dp)
                .size(34.dp, 4.dp).background(Dashboard.muted.copy(alpha = .28f), CircleShape))
            Row(
                Modifier.fillMaxWidth().padding(top = 1.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                DashboardTile(icon, Tile.Blue, 33.dp, 18.dp)
                Column(Modifier.weight(1f)) {
                    Text(title, Modifier.semantics { heading() }, color = Dashboard.ink,
                        fontWeight = FontWeight.Bold, fontSize = 19.sp, lineHeight = 24.sp, letterSpacing = 0.sp)
                    Text(subtitle, Modifier.padding(top = 3.dp), color = Dashboard.muted,
                        fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.sp)
                }
                Box(
                    Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(WcxIcons.X, "关闭", Modifier.size(18.dp), tint = Dashboard.muted)
                }
            }
            content()
        }
    }
}
