package com.Johnny.wcx.features.items.chat

import com.Johnny.wcx.siwc.SiwcEntry
import com.Johnny.wcx.siwc.SiwcUse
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
        AiConfig.Purpose.FRIEND_PROFILE to "档案整理与档案自动回复",
        AiConfig.Purpose.GROUP_DIGEST to "定时群聊摘要",
        AiConfig.Purpose.TOOLS to "定时每日总结",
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
            ModelPage.Overview -> Column(Modifier.fillMaxWidth().verticalScroll(scroll).padding(top = 8.dp, bottom = 12.dp)) {
                val ready = !account.isNullOrBlank() && AiConfig.account() == account
                val pickModel = rememberScopedModelPicker(context, account) { revision++ }
                val savedLabels = remember(account, revision, ready) {
                    SiwcUse.entries.associateWith { ChatGptModelLabels.read(account, it) }
                }
                ModelOverviewHeading("服务配置", add = { navigate(ModelPage.Providers) })
                Spacer(Modifier.height(6.dp))
                ModelOverviewCard {
                    ModelOverviewService("ChatGPT", "授权与默认模型", ModelServiceMark.CHATGPT_SIGN_IN, "账号登录") {
                        SiwcEntry.open(context, SiwcEntry.Page.ACCOUNT, AiConfig.isMasterEnabled)
                    }
                    state.providers.forEach { provider ->
                        ModelOverviewDivider()
                        ModelOverviewService(provider.name, provider.model, ModelServiceMark.api(provider.url, provider.protocol),
                            if (provider.protocol == AiWireProtocol.OLLAMA && provider.key.isBlank()) "免密钥" else "API Key"
                        ) { navigate(ModelPage.Edit(provider.id)) }
                    }
                }
                Spacer(Modifier.height(19.dp))
                ModelOverviewHeading("手动使用", "主动操作后使用")
                Spacer(Modifier.height(6.dp))
                ModelOverviewCard {
                    ProfileChoices(ReplyProfiles.Mode.MANUAL, state, savedLabels[SiwcUse.SMART_REPLY], pickModel) { revision++ }
                    key(account) {
                        listOf(SiwcUse.FRIEND_SUGGEST to WcxIcons.UserRound, SiwcUse.GROUP_DIGEST to WcxIcons.UsersRound,
                            SiwcUse.TEXT_TOOLS to MaterialSymbols.Outlined.Text_fields, SiwcUse.DAILY_REPORT to WcxIcons.Calendar
                        ).forEach { (use, icon) ->
                            ModelOverviewDivider()
                            val route = remember(account, use, ready, revision) {
                                account?.takeIf { ready }?.let { AiConfig.manualRoute(use, it) }
                            }
                            val inheritedId = if (ready) AiConfig.apiPurpose(use)?.let(AiConfig::providerId).orEmpty() else ""
                            ManualChoice(context, account, use, icon, state, ready, route, inheritedId, savedLabels[use],
                                pickModel) { revision++ }
                        }
                    }
                }
                AiHint("使用 ChatGPT 前，先确认要发送的内容。", Modifier.padding(start = 5.dp, top = 6.dp))
                Spacer(Modifier.height(15.dp))
                ModelOverviewHeading("自动运行", "仅支持 API Key")
                Spacer(Modifier.height(6.dp))
                ModelOverviewCard {
                    ProfileChoices(ReplyProfiles.Mode.AUTO, state, null, pickModel) { revision++ }
                    key(account) {
                        purposes.forEach { (purpose, label) ->
                            ModelOverviewDivider()
                            val icon = when (purpose) {
                                AiConfig.Purpose.FRIEND_PROFILE -> WcxIcons.Layers
                                AiConfig.Purpose.GROUP_DIGEST -> WcxIcons.Clock3
                                else -> WcxIcons.Calendar
                            }
                            val selected = account?.takeIf { ready }?.let {
                                val id = AiConfig.providerId(purpose)
                                state.providers.firstOrNull { it.id == id }
                            }
                            AccountChoice(label, icon, selected, state, ready) { provider ->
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
                AiHint("手动可单独选模型，不会改变定时授权。", Modifier.padding(start = 5.dp, top = 6.dp))
                if (!ready) AiHint("请先进入微信主界面，等待账号就绪。", Modifier.padding(start = 5.dp, top = 4.dp))
            }
        }
    }

    @Composable
    private fun AccountChoice(
        label: String, icon: ImageVector, selected: ReplyProfiles.Provider?, state: ReplyProfiles.State,
        ready: Boolean, onSelection: (ReplyProfiles.Provider?) -> Unit,
    ) {
        var expanded by remember(ready) { mutableStateOf(false) }
        Box {
            ModelAssignmentRow(label, if (ready) selected?.name ?: "未选择" else "账号未就绪",
                selected?.let { if (it.isComplete()) it.model else "API 配置不完整" }, icon,
                enabled = ready && state.providers.isNotEmpty()) { expanded = true }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                AiHint("仅用于 API 功能。更换定时模型后需重新授权。", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                (listOf(null) + state.providers).forEach { provider ->
                    DropdownMenuItem(text = { Text(provider?.let { "${it.name} · ${it.model}" } ?: "清除选择") },
                        onClick = { expanded = false; onSelection(provider) })
                }
            }
        }
    }

    @Composable
    private fun ManualChoice(
        context: ComponentActivity, account: String?, use: SiwcUse, icon: ImageVector,
        state: ReplyProfiles.State, ready: Boolean, route: AiConfig.ManualRoute?, inheritedId: String,
        savedLabel: String?, pickModel: (SiwcUse) -> Unit, changed: () -> Unit,
    ) {
        var expanded by remember(ready) { mutableStateOf(false) }
        val gpt = route?.kind == AiConfig.ManualKind.CHATGPT
        val apiId = when (route?.kind) {
            AiConfig.ManualKind.API -> route.providerId
            AiConfig.ManualKind.INHERIT -> inheritedId
            else -> ""
        }
        val profile = state.providers.firstOrNull { it.id == apiId }
        val model = route?.model.orEmpty().ifBlank { profile?.model.orEmpty() }
        val apiValid = profile != null && profile.isComplete(model) &&
            (route?.model.isNullOrBlank() || model in AiConfig.modelOptions(profile))
        fun update(next: AiConfig.ManualRoute) {
            expanded = false
            if (account == null || !runCatching { AiConfig.chooseManual(use, next, account) }.getOrDefault(false)) {
                showToast(context, "模型配置或微信账号已变化，请重新检查。")
                return
            }
            changed()
        }
        Box {
            ModelAssignmentRow(use.title, when {
                !ready -> "账号未就绪"
                gpt -> gptServiceLabel(savedLabel)
                route == null -> "配置不可用"
                profile != null -> profile.name
                apiId.isNotEmpty() -> "原配置不可用"
                else -> "未选择"
            }, when {
                gpt -> lastSavedLabel(savedLabel)
                profile != null -> if (apiValid) model else "API 模型不可用"
                else -> null
            }, icon, enabled = ready) { expanded = true }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                AiHint(if (use == SiwcUse.TEXT_TOOLS) "仅适用于手动文字。读图、搜索及需读取多会话的工具仍用 API。"
                    else "仅影响此手动用途。", Modifier.widthIn(max = 270.dp).padding(horizontal = 14.dp, vertical = 6.dp))
                DropdownMenuItem(text = { Text("ChatGPT 账号登录") },
                    trailingIcon = { ModelBadge("需确认", AiTint.GREEN) },
                    onClick = { update(AiConfig.ManualRoute(AiConfig.ManualKind.CHATGPT)) })
                DropdownMenuItem(text = { Text("选择 ChatGPT 模型") },
                    trailingIcon = { Icon(MaterialSymbols.Outlined.Open_in_new, null) },
                    onClick = { expanded = false; pickModel(use) })
                HorizontalDivider()
                val legacy = state.providers.firstOrNull { it.id == inheritedId }
                DropdownMenuItem(text = { Text(legacy?.let { "沿用原 API：${it.name} · ${it.model}" } ?: "沿用原 API 配置") },
                    trailingIcon = if (route?.kind == AiConfig.ManualKind.INHERIT) ({ ModelBadge("当前", AiTint.GREEN) }) else null,
                    onClick = { update(AiConfig.ManualRoute()) })
                state.providers.forEach { provider ->
                    DropdownMenuItem(text = { Text("${provider.name} · ${provider.model}") },
                        onClick = { update(AiConfig.ManualRoute(AiConfig.ManualKind.API, provider.id)) })
                }
                profile?.let {
                    val choices = AiConfig.modelOptions(it)
                    if (choices.size > 1) {
                        HorizontalDivider()
                        AiHint("选择「${it.name}」下的具体模型", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                        choices.forEach { choice ->
                            DropdownMenuItem(text = { Text(choice) }, onClick = {
                                update(AiConfig.ManualRoute(AiConfig.ManualKind.API, it.id, choice))
                            })
                        }
                    }
                }
            }
        }
    }

    private fun gptServiceLabel(saved: String?): String = if (saved == null) "ChatGPT" else "ChatGPT · 上次保存"

    private fun lastSavedLabel(label: String?): String = label ?: "未显示型号"

    private fun ReplyProfiles.Provider.isComplete(candidate: String = model) =
        hasCredentials && name.isNotBlank() && candidate.isNotBlank() && runCatching {
            protocol.endpoint(url, candidate).isHttps || (key.isBlank() && options.headers.isBlank())
        }.getOrDefault(false)

    @Composable
    private fun ProfileChoices(
        mode: ReplyProfiles.Mode, state: ReplyProfiles.State, savedLabel: String?,
        pickModel: (SiwcUse) -> Unit, changed: () -> Unit,
    ) {
        val manual = mode == ReplyProfiles.Mode.MANUAL
        val gpt = manual && state.manualChatGpt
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
            val candidate = (if (manual) state.manualModel else state.autoModel).ifEmpty { chosen?.model.orEmpty() }
            ModelAssignmentRow(if (manual) SiwcUse.SMART_REPLY.title else "AI 自动回复",
                if (gpt) gptServiceLabel(savedLabel) else chosen?.name ?: "未选择",
                if (gpt) lastSavedLabel(savedLabel)
                else chosen?.let { if (it.isComplete(candidate)) candidate else "API 配置不完整" },
                if (manual) WcxIcons.MessagesSquare else WcxIcons.Sparkles,
                enabled = manual || state.providers.isNotEmpty()) { expanded = true }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                AiHint("切换服务配置", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                if (manual) {
                    DropdownMenuItem(text = { Text("ChatGPT 账号登录") },
                        trailingIcon = { ModelBadge("需确认", AiTint.GREEN) },
                        onClick = { update { ReplyProfiles.bindManualChatGpt() } })
                    DropdownMenuItem(text = { Text("选择 ChatGPT 模型") },
                        trailingIcon = { Icon(MaterialSymbols.Outlined.Open_in_new, null) },
                        onClick = { expanded = false; pickModel(SiwcUse.SMART_REPLY) })
                    HorizontalDivider()
                }
                state.providers.forEach { p ->
                    DropdownMenuItem(text = { Text("${p.name} · ${p.model}") }, onClick = {
                        update { ReplyProfiles.bind(mode, p.id) }
                    })
                }
                if (chosen != null) {
                    val options = AiConfig.modelOptions(chosen)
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
        AiConfig.account()?.let { account ->
            SiwcUse.entries.forEach { use ->
                val purpose = AiConfig.apiPurpose(use) ?: return@forEach
                val route = AiConfig.manualRoute(use, account) ?: return@forEach
                if ((route.kind == AiConfig.ManualKind.API && route.providerId == id) ||
                    (route.kind == AiConfig.ManualKind.INHERIT && AiConfig.providerId(purpose) == id)) add(use.title)
            }
        }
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
