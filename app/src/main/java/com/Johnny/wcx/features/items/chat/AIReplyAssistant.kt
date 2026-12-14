package com.Johnny.wcx.features.items.chat

import com.Johnny.wcx.siwc.SiwcEntry
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.activity.settings.ai.*
import com.Johnny.wcx.ui.dashboard.WcxIcons
import com.Johnny.wcx.features.ai.AiWireProtocol
import androidx.compose.ui.graphics.vector.ImageVector
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.ai.AiAutoIncrementalScheduler
import com.Johnny.wcx.ai.AiDailyReport
import com.Johnny.wcx.ai.group.GroupDigestScheduler
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.android.showToast

internal object AIReplyAssistant {
    private const val CHATGPT_DEFAULT = "ChatGPT 账号 · 默认模型"
    private val purposes = listOf(
        AiConfig.Purpose.FRIEND_PROFILE to "好友档案、建议与档案自动回复",
        AiConfig.Purpose.GROUP_DIGEST to "群聊摘要",
        AiConfig.Purpose.TOOLS to "工具与每日总结",
    )

    @Composable
    fun Replies(context: ComponentActivity, models: () -> Unit, friends: () -> Unit) {
        val state = remember { ReplyProfiles.preview() }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (state.damaged) Text("模型配置读取失败，已暂停 AI 请求。", color = MaterialTheme.colorScheme.error)
            AiSection("手动回复") {
                ReplyToggle(context, SmartLongPressReply, "长按智能回复", "长按消息选「智能回复」。使用 ChatGPT 账号时，需在 WCX1 确认并复制草稿。")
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
        if (manual && state.manualChatGpt) return CHATGPT_DEFAULT
        val id = if (manual) state.manual else state.auto
        val provider = state.providers.firstOrNull { it.id == id } ?: return "未选择模型"
        val model = if (manual) state.manualModel else state.autoModel
        return "${provider.name} · ${model.ifEmpty { provider.model }}"
    }

    @Composable
    fun Models(context: ComponentActivity, account: String?, page: ModelPage, navigate: (ModelPage) -> Unit) {
        var revision by remember { mutableIntStateOf(0) }
        val state = remember(revision) { ReplyProfiles.preview() }
        val scroll = rememberScrollState()
        fun finish() {
            revision++
            navigate(ModelPage.Overview)
        }
        if (state.damaged) {
            Text("模型配置读取失败，原配置已保留。请恢复后再使用。", color = MaterialTheme.colorScheme.error)
            return
        }
        when (page) {
            ModelPage.Providers -> if (state.providers.size < 8) {
                ModelProviderPicker { navigate(ModelPage.Add(it)) }
            } else {
                // The registration lives in WCX, not in the eight API service slots.
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    AiHint("服务配置已达 8 份上限。OpenAI 的 ChatGPT 账号登录不占用配置名额。")
                    ChatGptAccountPanel { SiwcEntry.open(context, it, AiConfig.isMasterEnabled) }
                }
            }
            is ModelPage.Add, is ModelPage.Edit -> {
                val profile = if (page is ModelPage.Edit) {
                    state.providers.firstOrNull { it.id == page.id } ?: run {
                        Text("此配置已变更，请返回重试。")
                        return
                    }
                } else null
                AiModelEditor(profile, profile?.let { usageLabel(state, it.id) },
                    initial = (page as? ModelPage.Add)?.preset,
                    onPreset = { if (profile == null) navigate(ModelPage.Add(it)) },
                    onChatGpt = { SiwcEntry.open(context, it, AiConfig.isMasterEnabled) },
                    onDelete = { if (profile != null) confirmDelete(context, profile, ::finish) },
                    onDismiss = { navigate(page.parent() ?: ModelPage.Overview) }, onSaved = ::finish)
            }
            ModelPage.Overview -> Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 8.dp)) {
                AiHeading("服务配置", compact = true) {
                    androidx.compose.material3.TextButton(onClick = { navigate(ModelPage.Providers) },
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.textButtonColors(containerColor = AiTint.GREEN.background,
                            contentColor = AiTint.GREEN.ink)) {
                        Text("＋ 添加服务")
                    }
                }
                ModelCard {
                    if (state.providers.isEmpty()) AiHint("还没有 API 服务。ChatGPT 账号可在下方「手动回复」中选择。", Modifier.padding(16.dp))
                    state.providers.forEachIndexed { index, provider ->
                        if (index > 0) AiDivider(0.dp)
                        ModelRow(provider.name, "默认模型：" + provider.model, MaterialSymbols.Outlined.Key,
                            badge = if (provider.protocol == AiWireProtocol.OLLAMA && provider.key.isBlank())
                                "免密钥" else "API Key") { navigate(ModelPage.Edit(provider.id)) }
                    }
                }
                // Read the three account choices as one snapshot. Never fold a changed
                // or not-yet-ready account into a summary of the two global choices.
                val accountProviders = remember(account, revision) {
                    if (account.isNullOrBlank() || AiConfig.account() != account) null
                    else purposes.map { (purpose, _) ->
                        val id = AiConfig.providerId(purpose)
                        state.providers.firstOrNull { it.id == id }
                    }.takeIf { AiConfig.account() == account }
                }
                val shared = if (accountProviders == null) null else commonModel(listOf(
                    state.providers.firstOrNull { it.id == state.manual }?.let { it to state.manualModel.ifEmpty { it.model } },
                    state.providers.firstOrNull { it.id == state.auto }?.let { it to state.autoModel.ifEmpty { it.model } },
                ) + accountProviders.map { it?.let { p -> p to p.model } })
                ModelAssignmentCard(shared, accountProviders != null) {
                    ProfileChoices(ReplyProfiles.Mode.MANUAL, state, shared != null) { revision++ }
                    AiDivider(55.dp)
                    ProfileChoices(ReplyProfiles.Mode.AUTO, state, shared != null) { revision++ }
                    key(account) {
                        purposes.forEachIndexed { i, (purpose, label) ->
                            AiDivider(55.dp)
                            val icon = when (purpose) {
                                AiConfig.Purpose.FRIEND_PROFILE -> WcxIcons.Folder
                                AiConfig.Purpose.GROUP_DIGEST -> WcxIcons.UsersRound
                                else -> WcxIcons.ListChecks
                            }
                            AccountChoice(label, icon, accountProviders?.get(i), state,
                                accountProviders != null, shared != null) { provider ->
                                if (account != null) changeAiProvider(context, account, purpose, provider) {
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
    }

    // Only condense genuinely identical, usable assignments. The user must still
    // see unresolved, incomplete and overridden models individually.
    private fun commonModel(choices: List<Pair<ReplyProfiles.Provider, String>?>): String? {
        val (provider, model) = choices.firstOrNull() ?: return null
        if (!provider.isComplete(model)) return null
        return if (choices.all { it != null && it.first.id == provider.id && it.second == model })
            "${provider.name} · $model" else null
    }

    @Composable
    private fun AccountChoice(
        label: String, icon: ImageVector, selected: ReplyProfiles.Provider?, state: ReplyProfiles.State,
        ready: Boolean, condensed: Boolean, onSelection: (ReplyProfiles.Provider?) -> Unit,
    ) {
        var expanded by remember(ready) { mutableStateOf(false) }
        val summary = when {
            !ready -> "等待账号就绪"
            selected == null -> "未选择模型"
            else -> "${selected.name} · ${selected.model}" + if (selected.isComplete()) "" else " · 配置不完整"
        }
        Box {
            ModelAssignmentRow(label, summary.takeUnless { condensed }, icon,
                acrossAccounts = false, enabled = ready && state.providers.isNotEmpty()) {
                expanded = true
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                (listOf(null) + state.providers).forEach { provider ->
                    DropdownMenuItem(text = { Text(provider?.let { "${it.name} · ${it.model}" } ?: "清除选择") },
                        onClick = { expanded = false; onSelection(provider) })
                }
            }
        }
    }

    private fun ReplyProfiles.Provider.isComplete(candidate: String = model) =
        hasCredentials && name.isNotBlank() && candidate.isNotBlank() && runCatching {
            protocol.endpoint(url, candidate).isHttps || (key.isBlank() && options.headers.isBlank())
        }.getOrDefault(false)

    @Composable
    private fun ProfileChoices(mode: ReplyProfiles.Mode, state: ReplyProfiles.State, condensed: Boolean, changed: () -> Unit) {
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
        Box {
            val modelOverride = if (manual) state.manualModel else state.autoModel
            val label = modelLabel(state, mode) +
                if (chosen != null && !chosen.isComplete(modelOverride.ifEmpty { chosen.model })) " · 配置不完整" else ""
            ModelAssignmentRow(if (manual) "手动回复" else "AI 自动回复", label.takeUnless { condensed },
                if (manual) WcxIcons.MessagesSquare else MaterialSymbols.Outlined.Smart_toy,
                acrossAccounts = true, enabled = manual || state.providers.isNotEmpty()) { expanded = true }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                AiHint("切换服务配置", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                if (manual) {
                    // The encrypted account/default can predate this version. Offer the route
                    // even with zero API providers, without guessing or mirroring login state.
                    DropdownMenuItem(text = { Text(CHATGPT_DEFAULT) },
                        trailingIcon = { ModelBadge("需确认", AiTint.GREEN) },
                        onClick = { update { ReplyProfiles.bindManualChatGpt() } })
                }
                state.providers.forEach { p ->
                    DropdownMenuItem(text = { Text("${p.name} · ${p.model}") }, onClick = {
                        update { ReplyProfiles.bind(mode, p.id) }
                    })
                }
                if (chosen != null) {
                    val options = (listOf(chosen.model) + chosen.options.favorites + chosen.models)
                        .filter(String::isNotBlank).distinct()
                    if (options.size > 1) {
                        HorizontalDivider()
                        AiHint("切换「${chosen.name}」下的模型", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                        options.forEach { model ->
                            DropdownMenuItem(text = { Text(model) }, onClick = {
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

    private fun usageLabel(state: ReplyProfiles.State, id: String): String = buildList {
        if (state.manual == id) add("长按回复")
        if (state.auto == id) add("自动回复")
        purposes.forEach { (purpose, label) -> if (AiConfig.providerId(purpose) == id) add(label) }
    }.joinToString("、").ifEmpty { "暂未使用" }

    private fun confirmDelete(context: ComponentActivity, profile: ReplyProfiles.Provider, deleted: () -> Unit) {
        showComposeDialog(context) {
            var error by remember { mutableStateOf<String?>(null) }
            val state = remember { ReplyProfiles.preview() }
            val usage = usageLabel(state, profile.id)
            AlertDialogContent(
                title = { Text("删除模型配置") },
                text = { DefaultColumn(scrollable = true) {
                    Text("删除「${profile.name}」？当前账号使用范围：${usage}。其他账号若共用此配置也会受影响。")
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
}
