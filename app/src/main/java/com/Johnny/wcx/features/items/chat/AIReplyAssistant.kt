package com.Johnny.wcx.features.items.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.activity.settings.ai.AiSection
import com.Johnny.wcx.activity.settings.ai.AiRow
import com.Johnny.wcx.activity.settings.ai.AiProviderChoice
import com.Johnny.wcx.activity.settings.ai.changeAiProvider
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.ai.AiAutoIncrementalScheduler
import com.Johnny.wcx.ai.AiDailyReport
import com.Johnny.wcx.ai.group.GroupDigestScheduler
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.Johnny.wcx.features.ai.AiWireProtocol
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.android.showToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal object AIReplyAssistant {
    private val purposes = listOf(
        AiConfig.Purpose.FRIEND_PROFILE to "好友档案、建议与档案自动回复",
        AiConfig.Purpose.GROUP_DIGEST to "群聊摘要",
        AiConfig.Purpose.TOOLS to "工具与每日总结",
    )

    @Composable
    fun Replies(context: ComponentActivity, models: () -> Unit, friends: () -> Unit) {
        val state = remember { ReplyProfiles.read() }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (state.damaged) Text("模型配置读取失败，已暂停 AI 请求。", color = MaterialTheme.colorScheme.error)
            AiSection("手动回复") {
                ReplyToggle(context, SmartLongPressReply, "长按智能回复", "选择候选后填入草稿，由你发送")
                AiRow("回复模型", MaterialSymbols.Outlined.Cloud, modelLabel(state, ReplyProfiles.Mode.MANUAL), models)
                AiRow("候选数量、风格与上下文", MaterialSymbols.Outlined.Tune) {
                    SmartLongPressReply.onClick(context)
                }
            }
            AiSection("自动回复") {
                ReplyToggle(context, AIAutoReply, "AI 自动回复", "仅自动发送符合名单和规则的新消息")
                AiRow("回复模型", MaterialSymbols.Outlined.Cloud, modelLabel(state, ReplyProfiles.Mode.AUTO), models)
                AiRow("私聊、群聊与关键词规则", MaterialSymbols.Outlined.Rule_settings) { showReplyRules(context) }
            }
            AiSection("好友档案自动回复") {
                AiRow("管理已开启的好友", MaterialSymbols.Outlined.Person,
                    "在单个好友档案中开启。已开启的好友优先使用档案回复。", friends)
            }
        }
    }

    @Composable
    private fun ReplyToggle(context: ComponentActivity, feature: SwitchFeature, label: String, description: String) {
        var checked by remember(feature) { mutableStateOf(feature.configuredEnabled) }
        ListItem(headlineContent = { Text(label) }, supportingContent = { Text(description) },
            trailingContent = { Switch(checked = checked, onCheckedChange = { next ->
                if (feature.onBeforeToggle(next, context)) feature.applyToggle(next)
                checked = feature.configuredEnabled
            }) })
    }

    private fun modelLabel(state: ReplyProfiles.State, mode: ReplyProfiles.Mode): String {
        val manual = mode == ReplyProfiles.Mode.MANUAL
        val id = if (manual) state.manual else state.auto
        val provider = state.providers.firstOrNull { it.id == id } ?: return "未选择模型"
        val model = if (manual) state.manualModel else state.autoModel
        return "${provider.name} · ${model.ifEmpty { provider.model }}"
    }

    @Composable
    fun Models(context: ComponentActivity, account: String?) {
        var revision by remember { mutableIntStateOf(0) }
        val state = remember(revision) { ReplyProfiles.read() }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            AiSection("服务配置") {
                if (state.damaged) {
                    Text("模型配置读取失败，原配置已保留。请恢复后再使用。", color = MaterialTheme.colorScheme.error)
                } else {
                    state.providers.forEach { provider ->
                        AiRow(provider.name, MaterialSymbols.Outlined.Edit, provider.model) {
                            editProfile(context, provider, state) { revision++ }
                        }
                    }
                    AiRow("新增模型配置", MaterialSymbols.Outlined.Add) {
                        editProfile(context, null, state) { revision++ }
                    }
                }
            }
            if (!state.damaged && state.providers.isNotEmpty()) {
                AiSection("回复使用的模型") {
                    ProfileChoices(ReplyProfiles.Mode.MANUAL, state) { revision++ }
                    HorizontalDivider()
                    ProfileChoices(ReplyProfiles.Mode.AUTO, state) { revision++ }
                }
                AiSection("当前微信账号") {
                    if (account == null) Text("请先进入微信主界面，等待账号就绪。")
                    else purposes.forEach { (purpose, label) ->
                        Text(label, style = MaterialTheme.typography.titleSmall)
                        AiProviderChoice(purpose, revision) { provider ->
                            changeAiProvider(context, account, purpose, provider) {
                                revision++
                                when (purpose) {
                                    AiConfig.Purpose.FRIEND_PROFILE -> AiAutoIncrementalScheduler.wake()
                                    AiConfig.Purpose.GROUP_DIGEST -> GroupDigestScheduler.wake()
                                    else -> AiDailyReport.wake()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun ProfileChoices(mode: ReplyProfiles.Mode, state: ReplyProfiles.State, changed: () -> Unit) {
        val manual = mode == ReplyProfiles.Mode.MANUAL
        val selected = if (manual) state.manual else state.auto
        val chosen = state.providers.firstOrNull { it.id == selected }
        var expanded by remember { mutableStateOf(false) }
        fun update(block: () -> Unit) {
            expanded = false
            if (runCatching(block).isFailure) {
                showToast("无法保存模型选择，请检查配置后重试")
                changed()
                return
            }
            if (manual) SmartReplyClient.cancel(SmartReplyClient.Owner.MANUAL) else AIAutoReply.cancelPending()
            changed()
        }
        Column {
            AiRow(if (manual) "手动回复" else "AI 自动回复", MaterialSymbols.Outlined.Chat, modelLabel(state, mode)) {
                expanded = true
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                state.providers.forEach { p ->
                    DropdownMenuItem(text = { Text("${p.name} · ${p.model}") }, onClick = {
                        update { ReplyProfiles.bind(mode, p.id) }
                    })
                }
            }
        }
        if (chosen != null) {
            val options = (listOf(chosen.model) + chosen.models).filter(String::isNotBlank).distinct()
            if (options.size > 1) {
                var selecting by remember(selected) { mutableStateOf(false) }
                Column {
                    TextButton(onClick = { selecting = true }) { Text("切换此配置下的模型") }
                    DropdownMenu(expanded = selecting, onDismissRequest = { selecting = false }) {
                        options.forEach { model ->
                            DropdownMenuItem(text = { Text(model) }, onClick = {
                                selecting = false
                                update { ReplyProfiles.selectModel(mode, model) }
                            })
                        }
                    }
                }
            }
        }
    }

    fun showReplyRules(context: ComponentActivity) {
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
                "自动回复".takeIf { state.auto == profile.id }) +
                purposes.mapNotNull { (purpose, label) -> label.takeIf { AiConfig.providerId(purpose) == profile.id } }
            AlertDialogContent(
                title = { Text("删除模型配置") },
                text = { DefaultColumn(scrollable = true) {
                    Text("删除「${profile.name}」？当前账号使用范围：${usage.joinToString("、").ifEmpty { "暂未使用" }}。其他账号若共用此配置也会受影响。")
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
                    Text("当前账号使用范围：${usage.joinToString("、").ifEmpty { "暂未使用" }}。其他账号若共用此配置也会受影响。API 和密钥修改会影响这些模式；模型可在各模式中单独选择。")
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
                    Text("保存后可在「模型管理」中按用途选择。打开、保存和切换配置不发送测试请求。")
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
