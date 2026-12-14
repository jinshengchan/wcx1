package com.Johnny.wcx.siwc

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.siwc.auth.SiwcAuth

internal enum class SiwcAction {
    BACK, CANCEL, WELCOME, LOGIN, LOGOUT, MODELS, SAVE, DISPLAY_MODEL, SAMPLE, REPLY, GENERATE_TEXT, COPY, USAGE, PRIVACY, TERMS
}
internal enum class SiwcWork(val hint: String) {
    READ("正在读取本机授权…"), LOGIN("请在系统浏览器完成授权，然后返回 WCX1。"),
    LOGOUT("正在退出…"), MODELS("正在读取可用模型…"), SAVE("正在保存默认模型…"),
    SAMPLE("正在测试模型…"), REPLY("正在生成回复草稿…"), TEXT_TASK("正在生成…")
}

/** Activity-owned only. No saved-state, preferences, clipboard reads or in-host theme/config access. */
internal class SiwcUi(
    val page: SiwcEntry.Page, val enabled: Boolean, text: String?,
    val textTask: SiwcTextTask? = null, pickerUse: SiwcUse? = null,
) {
    val modelUse = when (page) {
        SiwcEntry.Page.MANUAL -> SiwcUse.SMART_REPLY
        SiwcEntry.Page.MODEL -> pickerUse
        SiwcEntry.Page.TEXT_TASK -> textTask?.use
        else -> null
    }
    val material = if (page == SiwcEntry.Page.TEXT_TASK && textTask != null) SiwcTextMaterial() else null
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
    val canGenerate get() = page !in listOf(SiwcEntry.Page.MODEL, SiwcEntry.Page.TEXT_TASK) && enabled && verifiedSelection
    val canSave get() = verifiedSelection &&
        (selected?.slug != status?.defaultModel || (modelUse != null && status?.purposeSaved != true))
    val canDisplayModel get() = page == SiwcEntry.Page.MODEL && modelUse != null && verifiedSelection &&
        status?.purposeSaved == true && selected?.slug == status?.defaultModel
    val canSubmitText get() = enabled && page == SiwcEntry.Page.TEXT_TASK &&
        verifiedSelection && material?.approved == true

    /** Called only after the user's connection test. Never restore an unverified cached model. */
    fun applyCatalog(catalog: List<SiwcModel>, priorChoice: String? = null) {
        val saved = status?.defaultModel
        models = catalog
        temporarySlug = priorChoice?.takeUnless { it == saved }
        val requested = temporarySlug ?: saved
        selected = when {
            requested != null -> catalog.firstOrNull { it.slug == requested }
            status?.defaultUnreadable == true || modelUse != null -> null
            else -> catalog.firstOrNull() // first use: a suggestion, not a saved preference
        }
        limit = false
        material?.revoke()
        draft = null
        notice = "" // Successful connection is shown inline, not a transient banner.
    }

    fun select(model: SiwcModel) {
        if (busy != null || model !in models) return
        temporarySlug = model.slug.takeUnless { it == status?.defaultModel }
        if (selected == model) return
        selected = model
        material?.revoke()
        draft = null
        notice = ""
    }

    fun resetCatalog() {
        material?.revoke()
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
        val picking = ui.page == SiwcEntry.Page.MODEL
        val task = ui.textTask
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
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
                Row(full.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(task?.title ?: ui.page.title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 21.sp)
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
                            Text(if (picking || task != null) "ChatGPT 账号" else ui.status?.accountLabel ?: "ChatGPT 账号", Modifier.weight(1f),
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
                        if (picking) hint(if (ui.modelUse == null) "保存后更新当前 ChatGPT 账号的默认模型，不会切换回复服务。"
                            else "${ui.modelUse.title}的模型仅为当前 ChatGPT 账号单独保存；微信只回显上次保存的型号。")
                        if (task != null) hint("仅处理你输入或粘贴的文字，不读取微信记录或联系人，不写回记录，也不发送消息。")
                        if (signed && !picking && task == null) {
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
                        val purposeSaved = ui.status?.purposeSaved == true
                        val isPinned = isDefault && (ui.modelUse == null || purposeSaved)
                        val inherited = ui.modelUse != null && !purposeSaved
                        FlowRow(full.semantics { liveRegion = LiveRegionMode.Polite },
                            horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(ui.modelUse?.let { "${it.title}模型" } ?: "模型配置", fontWeight = FontWeight.Bold, fontSize = 16.sp)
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
                                hint("${if (inherited) "账号默认" else "已保存"}：$saved。测试连接后，可用时会选中。")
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
                                        val selection = if (picking) "当前选择" else "本次使用"
                                        hint(if (isDefault) "$selection · ${if (purposeSaved) "此用途已保存" else "账号默认"}" else selection)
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
                                hint(when {
                                    picking -> "尚未保存，返回将放弃本次选择。"
                                    saved == null -> "尚未保存。保存后仅对当前账号生效。"
                                    else -> "仅本次切换，保存后才会更改默认模型。"
                                })
                            Button(onClick = { action(SiwcAction.SAVE) }, enabled = ui.canSave,
                                modifier = full.semantics { liveRegion = LiveRegionMode.Polite }, shape = shape,
                                colors = if (isPinned) ButtonDefaults.buttonColors(
                                    disabledContainerColor = success.copy(alpha = .10f), disabledContentColor = success
                                ) else ButtonDefaults.buttonColors()) {
                                Text(when {
                                    saving -> "正在保存…"
                                    isPinned -> if (purposeSaved) "✓  已保存此用途模型" else "✓  已保存为默认模型"
                                    ui.modelUse != null -> "保存此用途模型"
                                    else -> "保存为默认模型"
                                })
                            }
                            if (ui.canDisplayModel) TextButton(onClick = { action(SiwcAction.DISPLAY_MODEL) }, modifier = full) {
                                Text("返回并显示已保存型号")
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
                    } else if (task != null && ui.material != null) {
                        panel { SiwcTextTaskContent(ui, task, ui.material, action) }
                        ui.draft?.let { result ->
                            panel {
                                Text("生成结果", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text(result, fontSize = 16.sp, lineHeight = 24.sp)
                                hint("结果不会写入微信。可核对后自行复制。")
                                Button(onClick = { action(SiwcAction.COPY) }, enabled = ready,
                                    modifier = full, shape = shape) { Text("复制并返回") }
                            }
                        }
                    } else if (!picking && ui.page != SiwcEntry.Page.TEXT_TASK) panel {
                        Text("模型测试", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        hint("仅向 OpenAI 发送「" + SiwcProtocol.SAMPLE + "」，会使用 ChatGPT 套餐或点数。")
                        if (!ui.enabled) hint("AI 助手已关闭。请开启后重新进入此页。")
                        OutlinedButton(onClick = { action(SiwcAction.SAMPLE) }, enabled = ui.canGenerate,
                            modifier = full, shape = shape) { Text("发送测试消息") }
                        hint("在「模型管理 → 手动使用 → 智能回复」选择「ChatGPT 账号」，再长按微信普通文本点「智能回复」。需开启 AI 助手和长按智能回复。")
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

@Composable
private fun SiwcTextTaskContent(ui: SiwcUi, task: SiwcTextTask, material: SiwcTextMaterial, action: (SiwcAction) -> Unit) {
    val focus = LocalFocusManager.current
    val ready = ui.busy == null
    val m = Modifier.fillMaxWidth()
    val preview = material.preview
    if (preview == null) {
        Text("要处理的文字", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("请本人输入或用键盘粘贴有权分享的文字，先删除姓名、账号、电话等个人信息。不提交儿童个人信息。",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        OutlinedTextField(material.input, onValueChange = { material.edit(it); ui.draft = null },
            modifier = m, enabled = ready, minLines = 4, maxLines = 9,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            label = { Text("输入或粘贴纯文字") },
            isError = material.tooLong || (material.input.isNotBlank() && !material.canPreview),
            supportingText = {
                Text(when {
                    material.tooLong -> "超过 ${SiwcProtocol.MAX_MESSAGE} 字，未替换前一次输入。请缩短后再粘贴。"
                    material.input.isNotBlank() && !material.canPreview -> "文字含不可见控制符，请删除后再试。"
                    else -> "${material.input.length} / ${SiwcProtocol.MAX_MESSAGE}"
                })
            })
        OutlinedButton(enabled = ready && material.canPreview, modifier = m,
            onClick = { material.showPreview(); focus.clearFocus() }) { Text("预览将发送的文字") }
    } else {
        Text("将发送给 OpenAI", fontWeight = FontWeight.Bold, fontSize = 16.sp)
        Text("以下是完整原文及固定处理指令。不会添加聊天历史、账号、群名或其他资料。",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Surface(m, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Text(preview, Modifier.padding(12.dp), fontSize = 15.sp, lineHeight = 22.sp)
        }
        Text(task.prompt, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 20.sp)
        Text(ui.selected?.let { "模型：${it.label}（${it.slug}）" } ?: "请先测试连接并选择模型。", fontSize = 13.sp)
        Row(m.toggleable(value = material.approved, enabled = ready, role = Role.Checkbox, onValueChange = material::approve)
            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = material.approved, onCheckedChange = null, enabled = ready, modifier = Modifier.padding(start = 4.dp, end = 10.dp))
            Text("我确认有权发送以上文字，且已移除个人信息", fontSize = 14.sp)
        }
        Button(onClick = { action(SiwcAction.GENERATE_TEXT) }, enabled = ui.canSubmitText, modifier = m) {
            Text("确认发送并生成")
        }
        Text("使用 ChatGPT 套餐或点数。结果仅由你查看或复制。", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        TextButton(enabled = ready, onClick = { material.returnToEdit(); ui.draft = null }) { Text("返回编辑文字") }
    }
}
