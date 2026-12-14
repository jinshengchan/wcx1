package com.Johnny.wcx.features.items.chat

import com.Johnny.wcx.activity.settings.ai.AiShareImageButton

import android.content.Context
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.ai.AiAssistantTools
import com.Johnny.wcx.ai.AiDailyReport
import com.Johnny.wcx.ai.AiMomentsComment
import com.Johnny.wcx.ai.AiProfileStore
import com.Johnny.wcx.ai.AiTool
import com.Johnny.wcx.ai.MessageRendering
import com.Johnny.wcx.ai.group.GroupDigestConfig
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.features.ai.AiForegroundText
import com.Johnny.wcx.features.ai.textTask
import com.Johnny.wcx.features.ai.AiReplySettings
import com.Johnny.wcx.features.ai.ReasoningEffort
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.ui.WeChatInputBarMenuApi
import com.Johnny.wcx.features.api.ui.WeChatMessageContextMenuApi
import com.Johnny.wcx.features.api.ui.WeCurrentConversationApi
import com.Johnny.wcx.features.api.ui.WeMomentsApi
import com.Johnny.wcx.features.api.ui.WeMomentsContextMenuApi
import com.Johnny.wcx.features.core.ApiFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.utils.SendIcon
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.android.copyToClipboard
import com.Johnny.wcx.utils.android.showToast
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Send
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object AiToolSettings {
    enum class Entry(val label: String) {
        SUGGEST("双击回复建议"), DOUBLE_TAP("双击打开工具"), LONG_PRESS("长按消息打开工具"), OFF("关闭快捷入口")
    }

    var entry: Entry
        get() {
            val saved = WePrefs.getStringOrDef("ai_workbench_entry_mode", "")
            return Entry.entries.firstOrNull { it.name == saved }
                ?: if (WePrefs.getBoolOrDef("ai_workbench_double_tap", true)) Entry.SUGGEST else Entry.OFF
        }
        set(value) { WePrefs.putString("ai_workbench_entry_mode", value.name) }

    val doubleTapEnabled: Boolean get() = entry == Entry.SUGGEST

    fun enabled(tool: AiTool): Boolean = WePrefs.getBoolOrDef("ai_workbench_tool_${tool.name}", true)

    fun setEnabled(tool: AiTool, enabled: Boolean) =
        WePrefs.putBool("ai_workbench_tool_${tool.name}", enabled)
}

@Feature(name = "AI 助手菜单", categories = ["API"], description = "注册输入栏、消息和朋友圈里的 AI 工具")
object AiAssistantMenus : ApiFeature() {
    internal val inputTools = listOf(
        AiTool.CHAT_SUMMARY, AiTool.CHAT_TODAY, AiTool.TODO, AiTool.REPLY, AiTool.Q_AND_A, AiTool.ANNOUNCEMENT,
        AiTool.UNREAD, AiTool.TODAY, AiTool.WEEKLY, AiTool.SEARCH, AiTool.MINUTES, AiTool.NEED_REPLY,
    )
    internal val messageTools = listOf(AiTool.REMARK, AiTool.IMAGE, AiTool.POLISH, AiTool.LONG_TEXT)

    private fun available(tool: AiTool): Boolean = AiConfig.isMasterEnabled && AiToolSettings.enabled(tool)

    private val inputProvider = WeChatInputBarMenuApi.IActionItemsProvider {
        val talker = WeCurrentConversationApi.value
        inputTools.map { tool ->
            WeChatInputBarMenuApi.ActionItem(
                id = "wcx_ai_${tool.name}",
                icon = MaterialSymbols.Outlined.Send,
                label = "AI ${tool.title}",
                isSupported = { _, footer ->
                    available(tool) && WeCurrentConversationApi.chatFooter === footer && AiAssistantTools.visible(talker) &&
                        (tool !in listOf(AiTool.ANNOUNCEMENT, AiTool.MINUTES) || talker.endsWith("@chatroom"))
                },
                onClick = { context, footer ->
                    if (WeCurrentConversationApi.chatFooter === footer && WeCurrentConversationApi.value == talker) {
                        showAiTool(context, tool, talker = talker)
                    }
                },
            )
        }
    }

    private val messageProvider = WeChatMessageContextMenuApi.IMenuItemsProvider {
        messageTools.mapIndexed { index, tool ->
            WeChatMessageContextMenuApi.MenuItem(
                id = 777071 + index,
                text = "AI ${tool.title}",
                drawable = SendIcon,
                imageVector = MaterialSymbols.Outlined.Send,
                isSupported = { msg ->
                    available(tool) && AiAssistantTools.visible(msg.talker) && when (tool) {
                        AiTool.IMAGE -> msg.typeCode == MessageRendering.TYPE_IMAGE && msg.serverId > 0
                        AiTool.REMARK -> msg.type?.isText == true && !msg.isInGroupChat
                        AiTool.LONG_TEXT -> msg.type?.isText == true && msg.actualContent.length >= 80
                        else -> msg.type?.isText == true
                    }
                },
                multiSelect = WeChatMessageContextMenuApi.MultiSelectSupport.Unsupported,
                onClick = { view, _, msg ->
                    if (tool == AiTool.IMAGE) showAiTool(view.context, tool, talker = msg.talker, imageId = msg.serverId)
                    else showAiTool(view.context, tool, talker = msg.talker, selectedText = msg.actualContent)
                },
            )
        } + WeChatMessageContextMenuApi.MenuItem(
            id = 777900,
            text = "AI 助手",
            drawable = SendIcon,
            imageVector = MaterialSymbols.Outlined.Send,
            isSupported = { msg ->
                AiConfig.isMasterEnabled && AiToolSettings.entry == AiToolSettings.Entry.LONG_PRESS &&
                    AiAssistantTools.visible(msg.talker) && inputTools.any(::available)
            },
            multiSelect = WeChatMessageContextMenuApi.MultiSelectSupport.Unsupported,
            onClick = { view, _, msg ->
                if (AiToolSettings.entry == AiToolSettings.Entry.LONG_PRESS) showTools(view.context, msg.talker)
            },
        )
    }

    internal fun showTools(context: Context, talker: String) {
        val footer = WeCurrentConversationApi.chatFooter ?: return
        if (WeCurrentConversationApi.value != talker || !footer.isShown) return
        val actions = inputActions(context, footer)
        if (actions.isEmpty()) {
            showToast(context, "当前会话没有可用的 AI 工具")
            return
        }
        showComposeDialog(context) {
            AlertDialogContent(
                title = { Text("AI 助手") },
                text = {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                        actions.forEach { action ->
                            TextButton(onClick = {
                                onDismiss()
                                if (WeCurrentConversationApi.value == talker && footer.isShown &&
                                    action.isSupported(context, footer)) action.onClick(context, footer)
                            }) { Text(action.label) }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
            )
        }
    }

    private val momentsProvider = WeMomentsContextMenuApi.IMenuItemsProvider {
        listOf(WeMomentsContextMenuApi.MenuItem(
            id = 777075,
            text = "AI 帮我评论",
            drawable = SendIcon,
            shouldShow = { _, _ -> available(AiTool.MOMENTS_COMMENT) && AiConfig.isConfigured(AiConfig.Purpose.TOOLS) },
            onClick = { moment ->
                if (available(AiTool.MOMENTS_COMMENT)) {
                    val account = AiConfig.account()
                    val proto = runCatching { WeMomentsApi.getTimelineProto(moment.snsInfo) }.getOrNull()
                    val author = (proto?.userName ?: WeMomentsApi.getOwnerWxId(moment)).orEmpty()
                    val text = (proto?.contentDesc ?: WeMomentsApi.getContentText(moment.snsInfo)).orEmpty().trim()
                    val media = proto?.contentObj?.mediaList.orEmpty()
                    if (account == null || author == account || !AiAssistantTools.visible(author)) {
                        showToast(moment.activity, "这条朋友圈不适用 AI 评论")
                    } else if (text.isBlank() && media.isEmpty()) {
                        showToast(moment.activity, "这条朋友圈没有可用的正文或图片，可打开详情后再试")
                    } else {
                        val timeline = moment.timelineObject ?: WeMomentsApi.getNativeTimeline(moment.snsInfo)
                        val native = timeline?.let { runCatching { WeMomentsApi.getNativeMediaList(it) }.getOrNull() }
                        val post = AiMomentsComment.Post(author, text, media, native, proto?.contentObj?.type in listOf(5, 15))
                        showAiTool(moment.activity, AiTool.MOMENTS_COMMENT, talker = author, expectedAccount = account, momentsPost = post)
                    }
                }
            },
        ))
    }

    internal fun inputActions(context: Context, footer: ChatFooter): List<WeChatInputBarMenuApi.ActionItem> =
        if (AiConfig.isMasterEnabled) {
            inputProvider.getActionItems().filter { it.isSupported(context, footer) }
        } else emptyList()

    override fun onEnable() {
        WeChatInputBarMenuApi.addProvider(inputProvider)
        WeChatMessageContextMenuApi.addProvider(messageProvider)
        WeMomentsContextMenuApi.addProvider(momentsProvider)
    }

    override fun onDisable() {
        WeChatInputBarMenuApi.removeProvider(inputProvider)
        WeChatMessageContextMenuApi.removeProvider(messageProvider)
        WeMomentsContextMenuApi.removeProvider(momentsProvider)
    }
}

internal fun showAiTool(
    context: Context,
    tool: AiTool,
    talker: String? = null,
    selectedText: String? = null,
    imageId: Long? = null,
    workGroup: GroupDigestConfig? = null,
    expectedAccount: String? = null,
    onResult: ((String) -> Unit)? = null,
    momentsPost: AiMomentsComment.Post? = null,
) {
    if (!AiConfig.isMasterEnabled || !AiToolSettings.enabled(tool)) return
    val account = AiConfig.account()
    if (account == null || (expectedAccount != null && account != expectedAccount)) {
        showToast(context, "微信账号未就绪或已切换，请重新打开 AI 助手")
        return
    }
    val task = if (imageId == null && momentsPost == null && workGroup == null) tool.textTask() else null
    val manualUse = task?.use
    if (task != null && AiConfig.manualRoute(task.use, account)?.kind == AiConfig.ManualKind.CHATGPT) {
        if (talker == null || AiAssistantTools.visible(talker)) AiForegroundText.open(context, account, task)
        return
    }
    val selection = AiConfig.selection(AiConfig.Purpose.TOOLS, manualUse)?.takeIf { it.account == account }
    if (selection == null) {
        showToast(context, if (manualUse == null) "此工具仅支持原 API 配置，请在模型管理配置 API 服务。"
            else "请在模型管理重新选择此手动用途的模型。")
        return
    }
    val draftFooter = if (talker != null && tool.allowsDraft && WeCurrentConversationApi.value == talker)
        WeCurrentConversationApi.chatFooter?.let { java.lang.ref.WeakReference(it) } else null
    fun current() = AiConfig.isMasterEnabled && AiConfig.account() == selection.account &&
        AiToolSettings.enabled(tool) && (talker == null || AiAssistantTools.visible(talker)) &&
        AiConfig.selection(AiConfig.Purpose.TOOLS, manualUse)?.id == selection.id
    showComposeDialog(context) {
        val scope = rememberCoroutineScope()
        var input by remember { mutableStateOf("") }
        var result by remember { mutableStateOf("") }
        var errorMessage by remember { mutableStateOf("") }
        var loading by remember { mutableStateOf(false) }
        var includeProfile by remember { mutableStateOf(false) }
        var includeImages by remember { mutableStateOf(momentsPost?.hasImages == true) }
        var comment by remember { mutableStateOf<AiMomentsComment.Result?>(null) }
        var copiedIndex by remember { mutableStateOf<Int?>(null) }
        var showReasoning by remember { mutableStateOf(false) }
        val canIncludeProfile by androidx.compose.runtime.produceState(false, talker) {
            value = tool == AiTool.MOMENTS_COMMENT && talker != null && withContext(Dispatchers.IO) {
                AiProfileStore.readProfile(talker, selection.account)?.isReady == true
            }
        }
        val authorName by androidx.compose.runtime.produceState("", momentsPost?.author, selection.account) {
            val author = momentsPost?.author ?: return@produceState
            value = withContext(Dispatchers.IO) {
                if (AiConfig.account() != selection.account || !AiAssistantTools.visible(author)) return@withContext ""
                runCatching { WeDatabaseApi.getDisplayName(author).trim() }.getOrDefault("")
                    .takeUnless { it == author }.orEmpty().take(60)
            }
        }

        AlertDialogContent(
            title = { Text(tool.title) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    momentsPost?.let { post ->
                        Text(authorName.ifBlank { "发布者" }, style = MaterialTheme.typography.titleSmall)
                        val preview = post.text.take(240).let { if (post.text.length > it.length) "$it…" else it }
                        Text(
                            preview.ifBlank { if (post.video) "视频动态" else "图片动态" },
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val scopeDescription = when (tool) {
                        AiTool.UNREAD -> "近期未读会话的部分消息"
                        AiTool.NEED_REPLY -> "最近七天内活跃会话的部分消息"
                        AiTool.CHAT_TODAY -> "仅本会话今天的消息（最多 200 条，过长会截取）"
                        AiTool.TODAY, AiTool.DAILY_REPORT -> "今天活跃会话的部分消息"
                        AiTool.WEEKLY -> "本周活跃会话的部分消息"
                        AiTool.SEARCH -> "最近三十天内匹配关键词的消息片段"
                        AiTool.IMAGE -> "选中的图片"
                        AiTool.WORK_PROGRESS -> "该群最近七天的部分消息和已保存的工作目标"
                        AiTool.ANNOUNCEMENT, AiTool.MOMENTS_COPY -> "你填写的主题"
                        AiTool.MOMENTS_COMMENT -> "这条朋友圈的正文和下方勾选的素材"
                        AiTool.REMARK, AiTool.POLISH, AiTool.LONG_TEXT -> "选中的消息"
                        else -> "当前聊天的部分近期消息"
                    }
                    Text("生成时会发送$scopeDescription 至 ${selection.endpointHost}。")
                    if (momentsPost?.hasImages == true) {
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Checkbox(checked = includeImages, onCheckedChange = { includeImages = it }, enabled = !loading && comment == null)
                            Text(if (momentsPost.video) "同时发送视频封面（如可用）" else "同时发送最多 3 张图片")
                        }
                    }
                    if (canIncludeProfile) {
                        androidx.compose.foundation.layout.Row(
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = includeProfile, onCheckedChange = { includeProfile = it }, enabled = !loading && comment == null)
                            Text("同时发送好友档案摘要和近期事件标题")
                        }
                    }
                    tool.inputLabel?.let { label ->
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it.take(300) },
                            label = { Text(label) },
                            enabled = !loading,
                        )
                    }
                    if (loading) Text("正在生成…")
                    if (errorMessage.isNotBlank()) Text(errorMessage)
                    if (result.isNotBlank()) {
                        Text(result)
                        if (draftFooter != null) {
                            TextButton(enabled = !loading && result.length <= 4000, onClick = {
                                val footer = draftFooter.get()
                                val filled = runCatching {
                                    if (footer == null || !current() || !footer.isAttachedToWindow || !footer.isShown ||
                                        WeCurrentConversationApi.value != talker || WeCurrentConversationApi.chatFooter !== footer ||
                                        !footer.lastText.isNullOrEmpty()) false
                                    else {
                                        footer.setMode(1)
                                        if (!footer.lastText.isNullOrEmpty() || WeCurrentConversationApi.chatFooter !== footer ||
                                            WeCurrentConversationApi.value != talker || !current()) false
                                        else { footer.lastText = result; true }
                                    }
                                }.getOrDefault(false)
                                if (filled) {
                                    showToast(context, "已填入当前会话，请检查后手动发送")
                                    onDismiss()
                                } else showToast(context, "当前会话已变化或已有草稿，未覆盖输入框")
                            }) { Text(if (result.length > 4000) "内容过长，请复制后编辑" else "填入当前会话草稿") }
                        }
                        AiShareImageButton(context, selection.account, tool.title, result) {
                            talker == null || AiAssistantTools.visible(talker)
                        }
                    }
                    comment?.let { generated ->
                        generated.references?.let {
                            Text("参考档案  记忆 ${it.memories} · 标签 ${it.tags} · 事件 ${it.events}")
                        }
                        generated.note?.let { Text(it) }
                        if (generated.imagesUsed > 0) Text("已参考 ${generated.imagesUsed} 张图片")
                        generated.replies.forEachIndexed { index, reply ->
                            Text(reply)
                            TextButton(onClick = {
                                if (AiConfig.account() == selection.account && AiConfig.isMasterEnabled &&
                                    momentsPost?.author?.let(AiAssistantTools::visible) == true
                                ) {
                                    copyToClipboard(reply)
                                    copiedIndex = index
                                }
                            }) { Text(if (copiedIndex == index) "已复制" else "复制这条") }
                        }
                        AiShareImageButton(context, selection.account, tool.title, generated.replies.joinToString("\n\n")) {
                            momentsPost?.author?.let(AiAssistantTools::visible) == true
                        }
                        generated.reasoning?.takeIf { AiReplySettings.read().effort != ReasoningEffort.OFF }?.let { reasoning ->
                            TextButton(onClick = { showReasoning = !showReasoning }) {
                                Text(if (showReasoning) "收起思考过程" else "查看思考过程")
                            }
                            if (showReasoning) Text(reasoning)
                        }
                    }
                }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
            confirmButton = {
                val hasResult = result.isNotBlank() || comment != null
                if (result.isNotBlank()) {
                    TextButton(enabled = !loading, onClick = {
                        if (current()) copyToClipboard(result)
                    }) { Text("复制") }
                }
                if (!hasResult || (tool != AiTool.WORK_PROGRESS && tool != AiTool.DAILY_REPORT)) {
                    TextButton(
                        enabled = !loading && (tool.inputLabel == null || input.isNotBlank()) &&
                            (momentsPost == null || momentsPost.text.isNotBlank() || includeImages),
                        onClick = {
                            if (loading) return@TextButton
                            if (!current()) { errorMessage = "账号、工具或会话已变化，请重新打开"; return@TextButton }
                            val reportDate = if (tool == AiTool.DAILY_REPORT) LocalDate.now() else null
                            loading = true
                            errorMessage = ""
                            scope.launch {
                                try {
                                    val generated = withContext(Dispatchers.IO) {
                                        val binding = checkNotNull(AiConfig.capture(AiConfig.Purpose.TOOLS, manualUse)) {
                                            "AI 助手已关闭或模型不可用"
                                        }
                                        check(binding.id == selection.id && binding.account == selection.account) {
                                            "总开关、模型配置或微信账号已变化"
                                        }
                                        if (momentsPost != null) return@withContext AiMomentsComment.generate(
                                            momentsPost, binding, includeImages, includeProfile,
                                        )
                                        val response = AiAssistantTools.run(
                                            tool, binding, input.trim(), talker, selectedText, imageId, workGroup, reportDate,
                                        )
                                        if (reportDate != null) {
                                            check(AiDailyReport.saveReport(binding, reportDate, response)) {
                                                "总结保存失败，请检查模型和微信账号"
                                            }
                                        }
                                        response
                                    }
                                    check(current()) {
                                        "总开关或微信账号已变化"
                                    }
                                    when (generated) {
                                        is AiMomentsComment.Result -> {
                                            copiedIndex = null
                                            showReasoning = false
                                            comment = generated
                                        }
                                        is String -> {
                                            result = generated
                                            onResult?.invoke(generated)
                                        }
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    errorMessage = e.message ?: "生成失败"
                                } finally {
                                    loading = false
                                }
                            }
                        },
                    ) { Text(if (hasResult) "重新生成" else "生成") }
                }
            },
        )
    }
}
