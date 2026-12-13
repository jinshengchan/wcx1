package com.Johnny.wcx.features.items.chat

import android.content.Context
import androidx.activity.ComponentActivity
import com.Johnny.wcx.features.api.ui.WeChatInputBarMenuApi
import com.Johnny.wcx.features.api.ui.WeCurrentConversationApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.utils.android.showToast
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Language
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter

@Feature(
    name = "边写边译",
    categories = ["聊天"],
    description = "开启聊天输入栏增强后，从发送键或加号的长按菜单翻译当前草稿",
)
object InputBarTranslate : ClickableFeature(), WeChatInputBarMenuApi.IActionItemsProvider {
    override fun onClick(context: ComponentActivity) = showTranslationSettings(context)

    override fun onEnable() = WeChatInputBarMenuApi.addProvider(this)
    override fun onDisable() {
        WeChatInputBarMenuApi.removeProvider(this)
        cancelTranslation(draft = true)
    }

    override fun getActionItems() = listOf(
        WeChatInputBarMenuApi.ActionItem(
            id = "input_translate",
            icon = MaterialSymbols.Outlined.Language,
            label = "翻译输入框文本",
            isSupported = { _, footer -> available(footer) },
            onClick = ::open,
        ),
    )

    internal fun available(footer: ChatFooter): Boolean =
        isEnabled && ChatInputBarEnhancements.isEnabled && WeCurrentConversationApi.chatFooter === footer &&
            WeCurrentConversationApi.value.isNotBlank() && footer.isAttachedToWindow

    private fun open(context: Context, footer: ChatFooter) {
        if (!available(footer)) return
        val input = runCatching { footer.lastText }.getOrNull().orEmpty()
        if (input.isBlank()) {
            showToast(context, "请输入要翻译的文字")
            return
        }
        runCatching { showTranslation(context, footer, input, draft = footer) }.onFailure {
            showToast(context, "无法打开翻译")
        }
    }
}
