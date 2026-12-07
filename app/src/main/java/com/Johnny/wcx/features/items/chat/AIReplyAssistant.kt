package com.Johnny.wcx.features.items.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.Johnny.wcx.features.ai.AiWireProtocol
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Feature(name = "AI 回复助手", categories = ["聊天"],
    description = "长按智能回复、AI 自动回复及关键词规则：独立开关，统一模型配置与规则入口")
object AIReplyAssistant : ClickableFeature() {
    override val noSwitchWidget = true

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var revision by remember { mutableStateOf(0) }
            var manualOn by remember { mutableStateOf(SmartLongPressReply.configuredEnabled) }
            var autoOn by remember { mutableStateOf(AIAutoReply.configuredEnabled) }
            val state = remember(revision) { ReplyProfiles.read() }
            fun toggle(feature: SwitchFeature, next: Boolean) {
                if (feature.onBeforeToggle(next, context)) feature.applyToggle(next)
                revision++
            }
            AlertDialogContent(
                title = { Text("AI 回复助手") },
                text = {
                    DefaultColumn(scrollable = true) {
                        Text("长按回复只填入草稿；自动回复会按名单和规则发送。")
                        if (!com.Johnny.wcx.features.ai.AiConfig.isMasterEnabled) {
                            Text("AI 助手总开关当前关闭。模型配置可编辑，回复将在总开关开启后生效。")
                            TextButton(onClick = {
                                com.Johnny.wcx.activity.settings.ai.AiWorkbenchDialog(context)
                            }) { Text("打开 AI 助手设置") }
                        }
                        if (state.damaged) Text("模型配置读取失败，回复请求已暂停。原配置保留，请恢复配置后使用。")
                        ListItem(headlineContent = { Text("长按智能回复") },
                            supportingContent = { Text("选择候选后手动发送，保留已有草稿") },
                            trailingContent = { Switch(checked = manualOn, onCheckedChange = {
                                toggle(SmartLongPressReply, it); manualOn = SmartLongPressReply.configuredEnabled
                            }) })
                        ProfileChoices(ReplyProfiles.Mode.MANUAL, state) { revision++ }
                        TextButton(onClick = { SmartLongPressReply.onClick(context) }) { Text("候选数量、回复风格与上下文") }
                        ListItem(headlineContent = { Text("AI 自动回复") },
                            supportingContent = { Text("仅在你开启后处理符合规则的新消息") },
                            trailingContent = { Switch(checked = autoOn, onCheckedChange = {
                                toggle(AIAutoReply, it); autoOn = AIAutoReply.configuredEnabled
                            }) })
                        ProfileChoices(ReplyProfiles.Mode.AUTO, state) { revision++ }
                        TextButton(onClick = { showReplyRules(context) }) { Text("私聊、群聊及回复规则") }
                        Text("模型配置")
                        state.providers.forEach { provider ->
                            TextButton(onClick = { editProfile(context, provider, state) { revision++ } }) {
                                Text("编辑 ${provider.name} · ${provider.model}")
                            }
                        }
                        if (!state.damaged) TextButton(onClick = { editProfile(context, null, state) { revision++ } }) { Text("新增模型配置") }
                    }
                },
                confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
            )
        }
    }

    @Composable
    private fun ProfileChoices(mode: ReplyProfiles.Mode, state: ReplyProfiles.State, changed: () -> Unit) {
        Text("使用模型配置")
        val selected = if (mode == ReplyProfiles.Mode.MANUAL) state.manual else state.auto
        if (selected.isEmpty() && !state.damaged) Text("未选择配置，此模式不会请求 AI；请选择或新增配置。")
        val chosen = state.providers.firstOrNull { it.id == selected }
        val currentModel = (if (mode == ReplyProfiles.Mode.MANUAL) state.manualModel else state.autoModel)
            .ifEmpty { chosen?.model.orEmpty() }
        state.providers.forEach { p ->
            ListItem(modifier = Modifier.clickable {
                ReplyProfiles.bind(mode, p.id)
                if (mode == ReplyProfiles.Mode.AUTO) AIAutoReply.cancelPending()
                changed()
            }, headlineContent = { Text("${if (p.id == selected) "✓ " else ""}${p.name} · ${if (p.id == selected) currentModel else p.model}") })
        }
        if (chosen != null) {
            var expanded by remember(selected) { mutableStateOf(false) }
            val options = (listOf(chosen.model) + chosen.models).filter(String::isNotBlank).distinct()
            TextButton(onClick = { expanded = true }) { Text("当前模型：$currentModel ▾") }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { model -> DropdownMenuItem(text = { Text(model) }, onClick = {
                    ReplyProfiles.selectModel(mode, model)
                    if (mode == ReplyProfiles.Mode.AUTO) AIAutoReply.cancelPending()
                    else SmartReplyClient.cancel(SmartReplyClient.Owner.MANUAL)
                    expanded = false; changed()
                }) }
            }
            if (chosen.models.isEmpty()) Text("编辑此配置，读取并保存模型列表后，可在这里选择；也可手动填写模型。")
        }
    }

    private fun showReplyRules(context: ComponentActivity) {
        showComposeDialog(context) {
            var keywordOn by remember { mutableStateOf(KeywordAutoReply.configuredEnabled) }
            AlertDialogContent(
                title = { Text("私聊、群聊及回复规则") },
                text = { DefaultColumn(scrollable = true) {
                    TextButton(onClick = { AIAutoReply.onClick(context) }) { Text("AI 自动回复规则") }
                    Text("AI 的名单、触发条件、提示词及上下文设置。")
                    ListItem(headlineContent = { Text("关键词自动回复") },
                        supportingContent = { Text("独立开关，不调用 AI；关键词和 AI 同时命中时可能分别回复。") },
                        trailingContent = { Switch(checked = keywordOn, onCheckedChange = {
                            if (KeywordAutoReply.onBeforeToggle(it, context)) KeywordAutoReply.applyToggle(it)
                            keywordOn = KeywordAutoReply.configuredEnabled
                        }) })
                    TextButton(onClick = { KeywordAutoReply.onClick(context) }) { Text("私聊、群聊关键词及自定义回复") }
                    Text("关键词开关立即生效，私聊和群聊规则在关键词设置页保存。")
                } },
                confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
            )
        }
    }

    private fun confirmDelete(context: ComponentActivity, profile: ReplyProfiles.Provider, deleted: () -> Unit) {
        showComposeDialog(context) {
            var error by remember { mutableStateOf<String?>(null) }
            val state = remember { ReplyProfiles.read() }
            val usage = listOfNotNull("长按回复".takeIf { state.manual == profile.id },
                "自动回复".takeIf { state.auto == profile.id }).joinToString("、").ifEmpty { "暂未使用" }
            AlertDialogContent(
                title = { Text("删除模型配置") },
                text = { DefaultColumn(scrollable = true) {
                    Text("删除「${profile.name}」？当前用于：$usage。")
                    Text("删除后，使用此配置的模式将停止请求，需手动选择其他配置；不会自动切换模型。旧版迁移备份仍保留。")
                    error?.let { Text(it) }
                } },
                confirmButton = { TextButton(onClick = {
                    try {
                        val affected = ReplyProfiles.delete(profile.id)
                        if (ReplyProfiles.Mode.AUTO in affected) AIAutoReply.cancelPending()
                        if (ReplyProfiles.Mode.MANUAL in affected) SmartReplyClient.cancel(SmartReplyClient.Owner.MANUAL)
                        deleted(); onDismiss()
                    } catch (_: Exception) { error = "配置已变化或删除失败，请重新打开检查" }
                }) { Text("确认删除") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
            )
        }
    }

    private fun editProfile(context: ComponentActivity, profile: ReplyProfiles.Provider?, state: ReplyProfiles.State, changed: () -> Unit) {
        showComposeDialog(context) {
            val scope = rememberCoroutineScope()
            var name by remember { mutableStateOf(profile?.name ?: "新配置") }
            var url by remember { mutableStateOf(profile?.url ?: "https://api.deepseek.com/chat/completions") }
            var key by remember { mutableStateOf(profile?.key ?: "") }
            var model by remember { mutableStateOf(profile?.model ?: "deepseek-flash") }
            var protocol by remember { mutableStateOf(profile?.protocol ?: AiWireProtocol.CHAT) }
            var protocolMenu by remember { mutableStateOf(false) }
            var loading by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf<String?>(null) }
            var models by remember { mutableStateOf(profile?.models.orEmpty()) }
            val usage = listOfNotNull(
                "长按回复".takeIf { profile != null && state.manual == profile.id },
                "自动回复".takeIf { profile != null && state.auto == profile.id },
            ).joinToString("、").ifEmpty { "暂未使用" }
            AlertDialogContent(
                title = { Text("模型配置") },
                text = { DefaultColumn(scrollable = true) {
                    Text("当前用于：$usage。API 和密钥修改会影响这些模式；模型可在各模式中单独选择。")
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("配置名称") }, singleLine = true)
                    TextButton(onClick = { protocolMenu = true }) { Text("协议：${protocol.label} ▾") }
                    DropdownMenu(expanded = protocolMenu, onDismissRequest = { protocolMenu = false }) {
                        AiWireProtocol.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                if (protocol != option) { protocol = option; models = emptyList(); error = null }
                                protocolMenu = false
                            })
                        }
                    }
                    OutlinedTextField(
                        value = url,
                        onValueChange = { url = it; models = emptyList(); error = null },
                        label = { Text("API 地址") },
                        supportingText = { Text(when (protocol) {
                            AiWireProtocol.GEMINI -> "例如 https://generativelanguage.googleapis.com/v1beta"
                            AiWireProtocol.OLLAMA -> "例如 http://192.168.1.10:11434，内网 HTTP 请留空密钥"
                            AiWireProtocol.ANTHROPIC -> "例如 https://api.anthropic.com/v1"
                            AiWireProtocol.RESPONSES -> "例如 https://api.openai.com/v1"
                            AiWireProtocol.CHAT -> "通常填写到 /v1"
                        } + "。自定义完整请求路径可在末尾加 #。") },
                        singleLine = true
                    )
                    OutlinedTextField(value = key, onValueChange = { key = it; models = emptyList(); error = null }, label = { Text("API Key") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("默认模型名称") }, singleLine = true)
                    TextButton(enabled = !loading && (key.isNotBlank() || protocol == AiWireProtocol.OLLAMA), onClick = {
                        loading = true; error = null
                        val requestedUrl = url; val requestedKey = key.trim(); val requestedProtocol = protocol
                        fun stillCurrent() = url == requestedUrl && key.trim() == requestedKey && protocol == requestedProtocol
                        scope.launch {
                            try {
                                val endpoint = requestedProtocol.endpoint(requestedUrl, models = true)
                                val request = requestedProtocol.request(endpoint, requestedKey).build()
                                val list = requestedProtocol.modelIds(SmartReplyClient.request(request, SmartReplyClient.Owner.MODELS))
                                if (stillCurrent()) {
                                    models = list
                                    if (list.isEmpty()) error = "未返回模型，可手动填写"
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { if (stillCurrent()) error = SmartReplyClient.errorText(e) }
                            finally { loading = false }
                        }
                    }) { Text(if (loading) "读取中…" else "读取可用模型") }
                    models.forEach { id -> TextButton(onClick = { model = id }) { Text(id) } }
                    if (profile != null) TextButton(onClick = {
                        confirmDelete(context, profile) { changed(); onDismiss() }
                    }) { Text("删除此配置") }
                    error?.let { Text(it) }
                    Text("保存后，可在「使用模型配置」中为两种回复分别选择列表中的模型。打开、保存和切换配置不发送测试请求。")
                } },
                confirmButton = { TextButton(onClick = {
                    try {
                        ReplyProfiles.save(profile?.id, name, url, key, model, models, protocol)
                        AIAutoReply.cancelPending()
                        SmartReplyClient.cancel(SmartReplyClient.Owner.MANUAL)
                        changed(); onDismiss()
                    } catch (e: Exception) {
                        error = if (e is IllegalArgumentException) "请检查配置名称、密钥格式及模型；最多保留 8 份配置" else SmartReplyClient.errorText(e)
                    }
                }) { Text("保存") } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
            )
        }
    }
}
