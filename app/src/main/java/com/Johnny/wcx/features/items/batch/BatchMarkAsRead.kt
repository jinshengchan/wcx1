package com.Johnny.wcx.features.items.batch

import androidx.activity.ComponentActivity
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.items.beautify.WeChatQuickActions
import com.Johnny.wcx.ui.content.ContactsSelector
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.android.showToast

@Feature(
    name = "批量标为已读",
    categories = ["批量操作"],
    description = "选择多个好友或群聊后, 将它们的对话一次性标记为已读"
)
object BatchMarkAsRead : ClickableFeature() {

    override val noSwitchWidget = true

    override fun onClick(context: ComponentActivity) {
        val account = runCatching { WeApi.selfWxId }.getOrNull().orEmpty()
        val contacts = runCatching {
            check(account.isNotBlank() && WeDatabaseApi.isReady)
            val list = WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups()
            check(WeApi.selfWxId == account)
            list
        }.getOrElse { return showToast("微信账号或消息库尚未就绪") }

        showComposeDialog(context) {
            ContactsSelector(
                title = "选择要标为已读的对话",
                contacts = contacts,
                initialSelectedWxIds = emptySet(),
                onDismiss = onDismiss,
                onConfirm = { selectedWxIds ->
                    if (selectedWxIds.isEmpty()) {
                        showToast("请选择至少一个对话")
                        return@ContactsSelector
                    }

                    val selected = selectedWxIds.toSet()
                    onDismiss()
                    WeChatQuickActions.markReadAsync(selected, account)
                }
            )
        }
    }
}
