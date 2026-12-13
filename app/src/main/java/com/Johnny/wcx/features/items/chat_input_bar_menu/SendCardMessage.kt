package com.Johnny.wcx.features.items.chat_input_bar_menu

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Send_time_extension
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.WeMessageApi
import com.Johnny.wcx.features.api.ui.WeChatInputBarMenuApi
import com.Johnny.wcx.features.api.ui.WeCurrentConversationApi
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.android.showToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

@Feature(
    name = "发送卡片消息",
    categories = ["聊天"],
    description = "长按聊天输入栏，填写标题、描述、跳转网址和可选封面，预览确认后发送。兼容原来的 XML 卡片。"
)
object SendCardMessage : SwitchFeature() {
    private val provider = WeChatInputBarMenuApi.IActionItemsProvider {
        listOf(
            WeChatInputBarMenuApi.ActionItem(
                id = "send_card_message",
                icon = MaterialSymbols.Outlined.Send_time_extension,
                label = "发送卡片消息",
                onClick = ::openComposer
            )
        )
    }

    internal fun openComposer(context: Context, footer: ChatFooter) {
        val owner = runCatching { WeApi.selfWxId }.getOrDefault("")
        val target = WeCurrentConversationApi.value
        fun sameChat(): Boolean = owner.isNotBlank() && target.isNotBlank() &&
            owner == WeApi.selfWxId && target == WeCurrentConversationApi.value &&
            footer === WeCurrentConversationApi.chatFooter && footer.isAttachedToWindow

        if (!sameChat()) {
            showToast(context, "请重新进入聊天，再打开卡片编辑器")
            return
        }
        val input = runCatching { footer.lastText }.getOrNull().orEmpty()
        val xml = input.takeIf { it.contains("<appmsg") && it.contains("</appmsg>") }
        val initialLink = input.trim().takeIf { it.startsWith("https://", ignoreCase = true) }.orEmpty()
        showComposeDialog(context) {
            val recipient by produceState(target) {
                val name = withContext(Dispatchers.IO) {
                    runCatching { WeDatabaseApi.getDisplayName(target) }.getOrDefault(target)
                }
                if (sameChat() && name != target && name.isNotBlank()) value = "$name（$target）"
            }
            CardComposer(recipient, initialLink, xml, onDismiss) { card ->
                if (!dialog.isShowing || !sameChat()) return@CardComposer "会话或账号已变更，未发送。"
                val ok = if (xml != null) {
                    if (footer.lastText != xml) return@CardComposer "输入内容已变更，请重新打开。"
                    WeMessageApi.sendXmlAppMsg(target, xml)
                } else {
                    val draft = checkNotNull(card)
                    draft.validationError()?.let { return@CardComposer it }
                    val thumbnail = if (draft.cover.isBlank()) null else try {
                        withContext(Dispatchers.IO) { CardCover.load(draft.cover) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        return@CardComposer "封面加载失败，未发送。请使用 2 MB 以内的 HTTPS 图片直链，或去掉封面。"
                    }
                    currentCoroutineContext().ensureActive()
                    if (!dialog.isShowing || !sameChat()) return@CardComposer "会话或账号已变更，未发送。"
                    WeMessageApi.shareWebpage(target, draft.title, draft.description, draft.destination, thumbnail)
                }
                if (!ok) return@CardComposer "提交失败，请核对卡片内容或微信版本。"
                // Never erase an unrelated draft, or a draft typed during the download.
                if (xml != null && sameChat()) runCatching { if (footer.lastText == xml) footer.lastText = "" }
                showToast(context, "已提交给微信")
                null
            }
        }
    }

    override fun onEnable() {
        WeChatInputBarMenuApi.addProvider(provider)
    }

    override fun onDisable() {
        WeChatInputBarMenuApi.removeProvider(provider)
    }
}
