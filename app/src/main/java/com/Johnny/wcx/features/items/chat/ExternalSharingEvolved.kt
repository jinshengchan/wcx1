package com.Johnny.wcx.features.items.chat

import android.app.Person
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import androidx.activity.ComponentActivity
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature

import com.Johnny.wcx.utils.HostInfo
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.getSystemService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Feature(
    name = "分享进化",
    categories = ["聊天"],
    description = "让微信的系统分享菜单更易用 (没写完)"
)
object ExternalSharingEvolved : ClickableFeature() {

    private const val TAG = "ExternalSharingEvolved"

    private var refreshJob: Job? = null

    @Synchronized
    override fun onEnable() {
        if (refreshJob?.isActive == true) return
        refreshJob = CoroutineScope(Dispatchers.Main).launch {
            // A cold start can finish before the contact database is attached.
            repeat(21) { attempt ->
                if (WeDatabaseApi.isReady) {
                    updateSharingShortcuts()
                    return@launch
                }
                if (attempt < 20) delay(250)
            }
            WeLogger.w(TAG, "Share shortcuts skipped: contact database not ready.")
        }
    }

    @Synchronized
    override fun onDisable() {
        refreshJob?.cancel()
        refreshJob = null
    }

    @Synchronized
    override fun onClick(context: ComponentActivity) {
        refreshJob?.cancel()
        val ctx = HostInfo.application
        val sm = ctx.getSystemService<ShortcutManager>()

        sm.removeAllDynamicShortcuts()
    }

    private suspend fun updateSharingShortcuts() {
        val ctx = HostInfo.application
        val sm = ctx.getSystemService<ShortcutManager>()

        // 获取消息互动量排名前 3 的好友
        val topFriends = withContext(Dispatchers.IO) {
            WeDatabaseApi.getFriendsOrderedByMessageCount(3)
        }
        if (topFriends.isEmpty()) {
            WeLogger.w(TAG, "No top friends found to generate shortcuts.")
            return
        }

        val shortcuts = topFriends.map { (friend, _) ->
            val displayName = friend.remarkName.ifEmpty { friend.nickname }

            val contact = Person.Builder()
                .setName(displayName)
                .setKey(friend.wxId)
                .setImportant(true)
                .build()

            ShortcutInfo.Builder(ctx, "sharing_target_${friend.wxId}")
                .setShortLabel(displayName)
                .setPerson(contact)
                // 绑定到微信内置的系统分享匹配规则（通常对应其 shortcuts.xml 内置定义的 category）
                .setCategories(setOf("android.intent.category.DEFAULT"))
                .setIntent(
                    Intent(Intent.ACTION_SEND).apply {
                        component = ComponentName("com.tencent.mm", "com.tencent.mm.ui.tools.ShareImgUI")
                        type = "*/*"
                        // 核心：携带微信内部定向路由联系人的特定 Extra 字段，让 ShareImgUI 能够直接绕过选择人界面
                        putExtra("Select_Conv_User", friend.wxId)
                        putExtra("I_am_from_share_msg", true)
                        putExtra("Intent_Direct_Share", true)
                    }
                )
                .setLongLived(true)
                // 提示：如果需要展示真实头像，可以使用 Icon.createWithAdaptiveBitmap() 加载本地域名下的头像文件缓存
                .build()
        }

        if (!isActive) return
        sm.dynamicShortcuts = shortcuts
        WeLogger.d(TAG, "Successfully published ${shortcuts.size} modern direct-share targets.")
    }
}
