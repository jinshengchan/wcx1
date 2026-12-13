package com.Johnny.wcx.features.items.chat

import android.view.View
import androidx.activity.ComponentActivity
import com.Johnny.wcx.features.api.core.models.MessageInfo
import com.Johnny.wcx.features.api.core.models.MessageType
import com.Johnny.wcx.features.api.ui.WeChatMessageContextMenuApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.ui.utils.ChatInfoIcon
import com.Johnny.wcx.utils.android.showToast
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Language

@Feature(name = "消息翻译", categories = ["聊天"], description = "长按文字或引用消息，用 AI 或 Google 翻译成所选语言")
object MessageTranslate : ClickableFeature(), WeChatMessageContextMenuApi.IMenuItemsProvider {
    override fun onClick(context: ComponentActivity) = showTranslationSettings(context)

    override fun onEnable() = WeChatMessageContextMenuApi.addProvider(this)
    override fun onDisable() {
        WeChatMessageContextMenuApi.removeProvider(this)
        cancelTranslation(draft = false)
    }

    override fun getMenuItems() = listOf(
        WeChatMessageContextMenuApi.MenuItem(
            777101, "翻译", ChatInfoIcon, MaterialSymbols.Outlined.Language,
            isSupported = { msg -> isEnabled && runCatching { textOf(msg).isNotBlank() }.getOrDefault(false) },
            multiSelect = WeChatMessageContextMenuApi.MultiSelectSupport.Unsupported,
        ) { view, _, msg ->
            if (isEnabled) runCatching { open(view, msg) }.onFailure {
                showToast(view.context, "无法打开翻译")
            }
        },
    )

    private fun textOf(msg: MessageInfo): String {
        val text = when {
            msg.type == MessageType.QUOTE -> msg.quoteMsgActualContent ?: msg.actualContent
            msg.type?.isText == true -> msg.actualContent
            else -> return ""
        }.trim()
        return text.takeUnless { it.startsWith("<") }.orEmpty()
    }

    private fun open(view: View, msg: MessageInfo) {
        val text = textOf(msg)
        if (text.isNotBlank()) showTranslation(view.context, view.rootView, text)
    }
}
