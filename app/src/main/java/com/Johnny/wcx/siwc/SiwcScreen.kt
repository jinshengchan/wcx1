package com.Johnny.wcx.siwc

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.siwc.auth.SiwcAuth

internal enum class SiwcAction { BACK, CANCEL, WELCOME, LOGIN, LOGOUT, MODELS, SAVE, SAMPLE, REPLY, COPY, USAGE, PRIVACY, TERMS }
internal enum class SiwcWork(val hint: String) {
    READ("正在读取本机授权…"), LOGIN("请在系统浏览器完成授权，然后返回 WCX1。"),
    LOGOUT("正在退出…"), MODELS("正在读取可用模型…"), SAVE("正在保存默认模型…"),
    SAMPLE("正在测试模型…"), REPLY("正在生成回复草稿…")
}

/** Activity-owned only. No saved-state, preferences, clipboard reads or in-host theme/config access. */
internal class SiwcUi(val page: SiwcEntry.Page, val enabled: Boolean, text: String?) {
    var selectedText by mutableStateOf(text)
    var status by mutableStateOf<SiwcAuth.Status?>(null)
    var models by mutableStateOf(emptyList<SiwcModel>())
    var selected by mutableStateOf<SiwcModel?>(null)
    var temporarySlug by mutableStateOf<String?>(null)
        private set
    var draft by mutableStateOf<String?>(null)
    var busy by mutableStateOf<SiwcWork?>(null)
    var notice by mutableStateOf("")
    var limit by mutableStateOf(false)
    var welcome by mutableStateOf(false)
    private val verifiedSelection get() = !limit && busy == null && status?.planEnabled == true &&
        status?.signedIn == true && selected != null && selected in models
    val canGenerate get() = enabled && verifiedSelection
    val canSave get() = verifiedSelection && selected?.slug != status?.defaultModel

    /** Called only after the user's connection test. Never restore an unverified cached model. */
    fun applyCatalog(catalog: List<SiwcModel>, priorChoice: String? = null) {
        val saved = status?.defaultModel
        models = catalog
        temporarySlug = priorChoice?.takeUnless { it == saved }
        val requested = temporarySlug ?: saved
        selected = when {
            requested != null -> catalog.firstOrNull { it.slug == requested }
            status?.defaultUnreadable == true -> null
            else -> catalog.firstOrNull() // first use: a suggestion, not a saved preference
        }
        limit = false
        draft = null
        notice = "" // Successful connection is shown inline, not a transient banner.
    }

    fun select(model: SiwcModel) {
        if (busy != null || model !in models) return
        temporarySlug = model.slug.takeUnless { it == status?.defaultModel }
        if (selected == model) return
        selected = model
        draft = null
        notice = ""
    }

    fun resetCatalog() {
        models = emptyList()
        temporarySlug = null
        selected = null
        draft = null
    }
}

/** Match the model editor palette without initializing WeChat-only preferences in the module app. */
@Composable
internal fun SiwcScreen(ui: SiwcUi, action: (SiwcAction) -> Unit) {
    val dark = isSystemInDarkTheme()
    val scheme = if (dark) darkColorScheme(primary = Color(0xFFB4CBF2)) else lightColorScheme(
        primary = Color(0xFF326CF5), background = Color(0xFFF4F6FA), surface = Color.White,
        onSurface = Color(0xFF16223A), onSurfaceVariant = Color(0xFF54647D),
    )
    MaterialTheme(colorScheme = scheme) {
        val ready = ui.busy == null
        val signed = ui.status?.signedIn == true
        val allowed = signed && ui.status?.planEnabled == true
        val manual = ui.page == SiwcEntry.Page.MANUAL
        val full = Modifier.fillMaxWidth()
        val shape = RoundedCornerShape(14.dp)
        val success = if (dark) Color(0xFF7BDBBF) else Color(0xFF027C68)
        val line = scheme.onSurface.copy(alpha = if (dark) .16f else .08f)
        @Composable
        fun badge(label: String, positive: Boolean) {
            val color = if (positive) success else scheme.primary
            Surface(shape = RoundedCornerShape(8.dp), color = color.copy(alpha = .10f)) {
                Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = color,
                    fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
            }
        }
        @Composable
        fun hint(text: String) = Text(text, color = scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 20.sp)
        @Composable
        fun panel(content: @Composable ColumnScope.() -> Unit) {
            Surface(full, shape = RoundedCornerShape(19.dp), color = scheme.surface, border = BorderStroke(1.dp, line)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp), content = content)
            }
        }
        Surface(Modifier.fillMaxSize(), color = scheme.background, contentColor = scheme.onSurface) {
            Column(Modifier.safeDrawingPadding().padding(horizontal = 16.dp)) {
                Row(full.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ui.page.title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 21.sp)
                    TextButton(onClick = { action(SiwcAction.BACK) }) { Text("返回") }
                }
                val scroll = rememberScrollState()
                // Saving/refreshing a model stays anchored here. Only drafts and notices move focus.
                LaunchedEffect(ui.draft, ui.notice) {
                    if (ui.draft != null) {
                        // Bring the draft into view even after a long original message.
                        withFrameNanos { }
                        scroll.animateScrollTo(scroll.maxValue)
                    } else if (ui.notice.isNotEmpty()) scroll.animateScrollTo(0)
                }
                Column(full.weight(1f).verticalScroll(scroll).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    panel {
                        Row(full, verticalAlignment = Alignment.CenterVertically) {
                            Text(ui.status?.accountLabel ?: "ChatGPT 账号", Modifier.weight(1f),
                                fontWeight = FontWeight.Bold, fontSize = 17.sp)
                            badge(when {
                                allowed -> "已授权"
                                signed -> "待授权套餐"
                                ui.status != null -> "未登录"
                                else -> "未确认"
                            }, positive = allowed)
                        }
                        if (!allowed) {
                            hint(if (signed) "请重新授权使用 ChatGPT 套餐。也可返回选择独立计费的 API Key，不会自动切换。"
                            else "授权在系统浏览器完成。WCX1 仅在本机加密保存授权，微信不接收登录凭据。")
                            hint("生成或测试回复会将你确认的内容发给 OpenAI，使用 ChatGPT 套餐或点数。可随时退出并撤销授权。")
                            FlowRow {
                                TextButton(enabled = ready, onClick = { action(SiwcAction.PRIVACY) }) { Text("隐私政策") }
                                TextButton(enabled = ready, onClick = { action(SiwcAction.TERMS) }) { Text("使用条款") }
                            }
                            Button(onClick = { action(SiwcAction.LOGIN) }, enabled = ready, modifier = full,
                                shape = shape, colors = ButtonDefaults.buttonColors(
                                    containerColor = if (dark) Color.White else Color.Black,
                                    contentColor = if (dark) Color.Black else Color.White)) { Text("Continue with ChatGPT") }
                        }
                        if (signed) {
                            var confirming by remember(ui.status) { mutableStateOf(false) }
                            if (confirming) {
                                hint("确认退出当前账号并撤销授权？")
                                FlowRow {
                                    TextButton(enabled = ready, onClick = { confirming = false }) { Text("取消") }
                                    TextButton(enabled = ready, onClick = {
                                        confirming = false; action(SiwcAction.LOGOUT)
                                    }) { Text("确认退出") }
                                }
                            } else {
                                if (allowed) hint("使用 ChatGPT 套餐或点数 · 仅手动回复")
                                FlowRow(full, horizontalArrangement = Arrangement.SpaceBetween) {
                                    if (allowed && !ui.limit) TextButton(enabled = ready,
                                        onClick = { action(SiwcAction.USAGE) }) { Text("管理用量") }
                                    if (allowed) TextButton(enabled = ready,
                                        onClick = { action(SiwcAction.LOGIN) }) { Text("切换或重新授权") }
                                    TextButton(enabled = ready, onClick = { confirming = true }) { Text("退出账号") }
                                }
                            }
                        }
                    }
                    val work = ui.busy?.takeUnless { it == SiwcWork.SAVE || it == SiwcWork.MODELS }
                    if (work != null || ui.notice.isNotEmpty()) panel {
                        if (work != null) {
                            LinearProgressIndicator(full)
                            Text(work.hint)
                            if (work != SiwcWork.READ && work != SiwcWork.LOGOUT)
                                TextButton(onClick = { action(SiwcAction.CANCEL) }) { Text("取消") }
                        } else Text(ui.notice, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        if (ui.limit) Button(onClick = { action(SiwcAction.USAGE) }, enabled = ready,
                            modifier = full, shape = shape) { Text("管理用量") }
                    }
                    panel {
                        val saved = ui.status?.defaultModel
                        val savedModel = ui.models.firstOrNull { it.slug == saved }
                        val connected = ui.models.isNotEmpty()
                        val checking = ui.busy == SiwcWork.MODELS
                        val saving = ui.busy == SiwcWork.SAVE
                        val current = ui.selected
                        val isDefault = saved != null && current?.slug == saved
                        FlowRow(full.semantics { liveRegion = LiveRegionMode.Polite },
                            horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("模型配置", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            if (allowed) badge(when {
                                checking -> "连接中…"
                                connected -> "连接成功 · ${ui.models.size} 个可用"
                                else -> "待测试"
                            }, positive = connected)
                        }
                        when {
                            ui.status?.defaultUnreadable == true ->
                                Text("无法读取本机默认模型，请测试连接后重新选择并保存。", color = scheme.error)
                            saved != null && !connected ->
                                hint("已保存：$saved。测试连接后，可用时会自动选中。")
                            saved != null && savedModel == null ->
                                Text("默认模型 $saved 不在本次列表中。原设置已保留。" +
                                    if (current == null) "请手动选择。" else "", color = scheme.error)
                            savedModel != null && !isDefault ->
                                hint("原默认模型：${savedModel.label}（$saved）")
                        }
                        if (connected) {
                            if (ui.temporarySlug != null && current == null)
                                Text("上次选择的模型已不可用，请重新选择。", color = scheme.error)
                            var expanded by remember(ui.models) { mutableStateOf(false) }
                            Box(full) {
                                OutlinedButton(enabled = ready, onClick = { expanded = true },
                                    modifier = full, shape = shape, border = BorderStroke(1.dp, scheme.primary.copy(alpha = .45f)),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        hint(if (isDefault) "本次使用 · 当前账号默认" else "本次使用")
                                        Text(current?.label ?: "请选择模型", fontSize = 16.sp, lineHeight = 23.sp,
                                            fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
                                        if (current != null && current.label != current.slug) hint(current.slug)
                                    }
                                    Text("▾", fontSize = 18.sp)
                                }
                                DropdownMenu(expanded, { expanded = false }) {
                                    ui.models.forEach { model ->
                                        DropdownMenuItem(text = {
                                            Column {
                                                Text(model.label + if (model.slug == saved) " · 默认" else "")
                                                if (model.label != model.slug) hint(model.slug)
                                            }
                                        }, onClick = {
                                            expanded = false
                                            ui.select(model)
                                        })
                                    }
                                }
                            }
                            if (!isDefault && current != null)
                                hint(if (saved == null) "尚未保存。保存后仅对当前账号生效。" else "仅本次切换，保存后才会更改默认模型。")
                            Button(onClick = { action(SiwcAction.SAVE) }, enabled = ui.canSave,
                                modifier = full.semantics { liveRegion = LiveRegionMode.Polite }, shape = shape,
                                colors = if (isDefault) ButtonDefaults.buttonColors(
                                    disabledContainerColor = success.copy(alpha = .10f), disabledContentColor = success
                                ) else ButtonDefaults.buttonColors()) {
                                Text(when {
                                    saving -> "正在保存…"
                                    isDefault -> "✓  已保存为默认模型"
                                    else -> "保存为默认模型"
                                })
                            }
                            HorizontalDivider(color = line)
                            Row(full, verticalAlignment = Alignment.CenterVertically) {
                                Text("仅更新列表，不发送聊天内容。", Modifier.weight(1f),
                                    color = scheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 20.sp)
                                TextButton(onClick = { action(SiwcAction.MODELS) }, enabled = ready && allowed) {
                                    Text("测试连接")
                                }
                            }
                        } else if (checking) {
                            LinearProgressIndicator(full)
                            TextButton(onClick = { action(SiwcAction.CANCEL) }) { Text("取消") }
                        } else {
                            hint("测试连接只读取当前账号的模型列表，不发送聊天内容。")
                            OutlinedButton(onClick = { action(SiwcAction.MODELS) },
                                enabled = ready && allowed, modifier = full, shape = shape) { Text("测试连接") }
                        }
                    }
                    if (manual) {
                        panel {
                            Text("待回复原文", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(ui.selectedText.orEmpty(), fontSize = 16.sp, lineHeight = 24.sp)
                            HorizontalDivider()
                            hint("确认后仅将上方原文及固定的草拟指令发送给 OpenAI，不附加历史、联系人或群资料。请勿提交未获许可的信息或儿童个人信息。")
                            hint("仅生成草稿。不会发送到微信，也不会调用其他模型。")
                            if (ui.models.isEmpty() && allowed) hint("请先测试连接，确认本次使用的模型。")
                            Button(onClick = { action(SiwcAction.REPLY) },
                                enabled = ui.canGenerate && !ui.selectedText.isNullOrBlank(),
                                modifier = full, shape = shape) { Text("确认发给 OpenAI，生成草稿") }
                            if (ui.busy == SiwcWork.REPLY) TextButton(onClick = { action(SiwcAction.CANCEL) }) { Text("生成中 · 取消") }
                        }
                        ui.draft?.let { result ->
                            panel {
                                Text("回复草稿", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text(result, fontSize = 16.sp, lineHeight = 24.sp)
                                hint("请先核对草稿。复制后需自行粘贴并发送。")
                                Button(onClick = { action(SiwcAction.COPY) }, enabled = ready,
                                    modifier = full, shape = shape) { Text("复制草稿并返回") }
                            }
                        }
                    } else panel {
                        Text("模型测试", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        hint("仅向 OpenAI 发送「" + SiwcProtocol.SAMPLE + "」，会使用 ChatGPT 套餐或点数。")
                        if (!ui.enabled) hint("AI 助手已关闭。请开启后重新进入此页。")
                        OutlinedButton(onClick = { action(SiwcAction.SAMPLE) }, enabled = ui.canGenerate,
                            modifier = full, shape = shape) { Text("发送测试消息") }
                        hint("在「模型管理 → 手动回复」选择「ChatGPT 账号」，再长按微信普通文本点「智能回复」。需开启 AI 助手和长按智能回复。")
                    }
                }
            }
        }
        if (ui.welcome) AlertDialog(onDismissRequest = { action(SiwcAction.WELCOME) },
            title = { Text("已启用 ChatGPT 套餐") },
            text = { Text("在 WCX1 中生成或测试回复会使用你的 ChatGPT 套餐或点数。你可在 ChatGPT 设置中管理用量。") },
            confirmButton = { TextButton(onClick = { action(SiwcAction.WELCOME) }) { Text("知道了") } })
    }
}
