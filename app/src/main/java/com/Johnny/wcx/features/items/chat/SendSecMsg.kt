package com.Johnny.wcx.features.items.chat

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Lock
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import dev.ujhhgtg.reflekt.reflekt

import com.Johnny.wcx.dexkit.abc.IResolveDex
import com.Johnny.wcx.dexkit.dsl.dexMethod
import com.Johnny.wcx.features.api.core.models.MessageInfo
import com.Johnny.wcx.features.api.ui.WeChatInputBarMenuApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature

import com.Johnny.wcx.preferences.WePrefs.Companion.prefOption
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.content.m3.RadioButtonWidget
import com.Johnny.wcx.ui.content.m3.SegmentedColumn
import com.Johnny.wcx.ui.content.m3.TextFieldDialogWidget
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToast
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 安全消息发送器。
 *
 * 在自己发出的文本消息入库前向 msgsource 合并
 * `<sec_msg_node><sfn>1</sfn><bubble-type>2</bubble-type></sec_msg_node>` 标记
 * (微信 8.0.72 已验证实现)。消息带标记入库后, doScene 组装发送请求时
 * MsgSource 即包含 sec_msg_node, 双方长按该消息时菜单只剩"删除"。
 *
 * 故意不带 fold-reduce 字段, 否则微信会把长文本折叠成"…更多信息";
 * "只剩删除"菜单由 sfn=1 / bubble-type=2 触发即可。
 *
 * 两种工作模式:
 * - 被动模式 (默认): 功能开启时, 所有自己发出的文本消息一律注入标记;
 * - 主动模式: 平时不注入; 长按发送按钮弹出输入栏菜单, 点击"发送安全消息"
 *   后模拟点击原生发送按钮 (保留引用、@ 等全部原生能力), 仅对这一次
 *   发送流程内入库的文本消息注入标记。
 *
 * 跨版本锚点 (8.0.65–8.0.77 混淆名各不相同, 不使用类名/方法名):
 * - 消息入库方法: MsgInfoStorage 中 "Error insert message msg:%s talker:%s"
 *   日志唯一 (8.0.72 为 h9.ta(f9, boolean), 其余版本名不同但签名一致);
 * - sec_msg_node 合并方法: MsgSourceHelper 中唯一的
 *   "(?s)<sec_msg_node[^>]*>.*?</sec_msg_node>" 正则字面量 (8.0.72 为 az0.ia.O,
 *   8.0.65 为 zt0.t9.N), 签名均为 static (msgInfo, String, boolean) -> void。
 */
@Feature(
    name = "安全消息发送",
    categories = ["聊天"],
    description = "尝试限制文本消息的长按菜单，不提供加密或防截屏保护。可选择全部文本、发送菜单或前缀触发。"
)
object SendSecMsg : ClickableFeature(), IResolveDex {

    /** 被动模式: 所有自己发出的文本消息一律注入标记 */
    private const val MODE_PASSIVE = 0

    /** 主动模式 (加号菜单): 长按发送按钮, 通过输入栏菜单主动发送 */
    private const val MODE_ACTIVE_MENU = 1

    /** 主动模式 (触发前缀): 以触发前缀开头的文本剥去前缀后注入标记 */
    private const val MODE_ACTIVE_PREFIX = 2

    private var mode by prefOption("sec_msg_mode", MODE_PASSIVE)
    private var triggerPrefix by prefOption("sec_msg_trigger_prefix", "#sec")

    // 不能带 fold-reduce 字段, 否则微信会把长文本折叠成"…更多信息"
    private const val SEC_XML = "<sec_msg_node><sfn>1</sfn><bubble-type>2</bubble-type></sec_msg_node>"

    // 原生发送和入库可能不在同一线程。一次性状态必须原子消费；
    // 新的普通点击、切换模式、操作失败或停用均撤销上一次未完成的请求。
    private val pendingSecSend = AtomicBoolean()
    private val fromMenu = ThreadLocal<Boolean>()

    // 消息入库方法 (文本发送 NetSceneSendMsg 构造时调用), (msgInfo, boolean) -> long
    private val methodInsertMessage by dexMethod {
        searchPackages("com.tencent.mm.storage")
        matcher {
            usingEqStrings("Error insert message msg:%s talker:%s")
            paramCount(2)
            returnType("long")
        }
    }

    // MsgSourceHelper 合并方法: static (msgInfo, String secXml, boolean) -> void
    private val methodMergeSecNode by dexMethod {
        matcher {
            usingEqStrings("(?s)<sec_msg_node[^>]*>.*?</sec_msg_node>")
            paramCount(3)
            returnType("void")
        }
    }

    override val unavailableReason: String?
        get() = if (methodInsertMessage.isPlaceholder || methodMergeSecNode.isPlaceholder) {
            "安全消息接口尚未适配，请先检查 DEX。此功能不提供加密。"
        } else null

    private val provider = WeChatInputBarMenuApi.IActionItemsProvider {
        if (mode != MODE_ACTIVE_MENU) return@IActionItemsProvider emptyList()

        listOf(
            WeChatInputBarMenuApi.ActionItem(
                id = "send_sec_msg",
                icon = MaterialSymbols.Outlined.Lock,
                label = ("发送安全消息"),
                onClick = { context, chatFooter ->
                    if (!isActive || mode != MODE_ACTIVE_MENU) return@ActionItem
                    pendingSecSend.set(false)
                    if (runCatching { chatFooter.lastText }.getOrNull().isNullOrBlank()) {
                        showToast(context, "请确认输入框内有文字")
                        return@ActionItem
                    }

                    // 只沿用原生发送，不自动重试；异常发生时不能确定原消息是否已发出。
                    fromMenu.set(true)
                    try {
                        pendingSecSend.set(true)
                        WeChatInputBarMenuApi.performSend(chatFooter)
                    } catch (_: Exception) {
                        pendingSecSend.set(false)
                        showToast(context, "无法确认发送结果，请先检查聊天记录")
                    } finally {
                        fromMenu.remove()
                    }
                }
            )
        )
    }

    override fun onEnable() {
        methodInsertMessage.hookBefore {
            val raw = args?.getOrNull(0) ?: run {
                pendingSecSend.set(false)
                return@hookBefore
            }
            // MessageInfo 的字段是延迟读取，保护范围要覆盖字段访问，而不只是构造函数。
            val ownText = runCatching {
                val info = MessageInfo(raw)
                info.isSend == 1 && info.typeCode == 1
            }.getOrElse {
                pendingSecSend.set(false)
                return@hookBefore
            }
            if (!ownText) return@hookBefore

            val requested = pendingSecSend.getAndSet(false)
            if (mode != MODE_PASSIVE && !requested) return@hookBefore

            // 不记录消息正文、对象或异常参数。
            runCatching { methodMergeSecNode.method.invoke(null, raw, SEC_XML, false) }
                .onFailure {
                    WeLogger.w("SendSecMsg", "消息标记未应用")
                    showToast("消息标记未生效，消息可能按普通文本发出")
                }
        }

        WeChatInputBarMenuApi.methodSendMessage.hookBefore {
            if (fromMenu.get() == true) return@hookBefore
            pendingSecSend.set(false)
            if (mode != MODE_ACTIVE_PREFIX) return@hookBefore
            val prefix = triggerPrefix
            if (prefix.isBlank()) return@hookBefore

            val chatFooter = runCatching {
                thisObject?.reflekt()?.firstField { type = ChatFooter::class }?.get() as? ChatFooter
            }.getOrNull() ?: return@hookBefore
            val text = runCatching { chatFooter.lastText }.getOrNull() ?: return@hookBefore
            if (!text.startsWith(prefix)) return@hookBefore
            val body = text.removePrefix(prefix)
            if (body.isBlank()) return@hookBefore

            chatFooter.lastText = body
            pendingSecSend.set(true)
        }

        WeChatInputBarMenuApi.addProvider(provider)
    }

    override fun onDisable() {
        pendingSecSend.set(false)
        WeChatInputBarMenuApi.removeProvider(provider)
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var currentMode by remember { mutableIntStateOf(mode) }
            var currentPrefix by remember { mutableStateOf(triggerPrefix) }

            fun selectMode(value: Int) {
                pendingSecSend.set(false)
                mode = value
                currentMode = value
            }

            AlertDialogContent(
                title = { Text("安全消息发送") },
                text = {
                    SegmentedColumn(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        title = "只影响长按菜单，不加密消息，也不能防止截屏。",
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        item {
                            RadioButtonWidget(
                                iconPlaceholder = false,
                                title = "被动模式",
                                description = "功能开启时，对所有自己发出的文本消息生效",
                                selected = currentMode == MODE_PASSIVE,
                                onClick = { selectMode(MODE_PASSIVE) },
                            )
                        }
                        item {
                            RadioButtonWidget(
                                iconPlaceholder = false,
                                title = "主动模式 (加号菜单)",
                                description = "默认不生效；长按发送按钮点击「发送安全消息」，将当前输入框内容作为安全消息发送",
                                selected = currentMode == MODE_ACTIVE_MENU,
                                onClick = { selectMode(MODE_ACTIVE_MENU) },
                            )
                        }
                        item {
                            RadioButtonWidget(
                                iconPlaceholder = false,
                                title = "主动模式 (触发前缀)",
                                description = "仅以触发前缀开头的文本消息作为安全消息发送，发送时剥去前缀",
                                selected = currentMode == MODE_ACTIVE_PREFIX,
                                onClick = { selectMode(MODE_ACTIVE_PREFIX) },
                            )
                        }
                        item(key = "trigger_prefix", animatedVisibility = currentMode == MODE_ACTIVE_PREFIX) {
                            TextFieldDialogWidget(
                                title = "触发前缀",
                                value = currentPrefix,
                                valueHint = "未设置有效前缀，不会触发",
                                onValueChange = {
                                    if (it.isBlank()) showToast(context, "前缀不能为空，已保留原设置")
                                    else {
                                        pendingSecSend.set(false)
                                        triggerPrefix = it
                                        currentPrefix = it
                                    }
                                },
                                dialogTitle = "触发前缀",
                                confirmLabel = "确定",
                                dismissLabel = "取消",
                            )
                        }
                    }
                },
                dismissButton = {
                    TextButton(onDismiss) { Text("关闭") }
                },
            )
        }
    }
}
