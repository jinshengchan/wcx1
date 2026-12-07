package com.Johnny.wcx.features.items.chat

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import com.Johnny.wcx.features.api.ui.WeChatMessageContextMenuApi
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.ui.utils.ChatInfoIcon
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToast
import com.Johnny.wcx.utils.android.writeDownloadExport
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Info
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Feature(name = "消息截图", categories = ["聊天"], description = "长按消息，将这条消息保存为 PNG")
object MessageScreenshot : SwitchFeature(), WeChatMessageContextMenuApi.IMenuItemsProvider {
    override val defaultEnabled = true

    override fun onEnable() = WeChatMessageContextMenuApi.addProvider(this)

    override fun onDisable() = WeChatMessageContextMenuApi.removeProvider(this)

    override fun getMenuItems() = listOf(
        WeChatMessageContextMenuApi.MenuItem(
            id = 777301,
            text = "截图这条",
            drawable = ChatInfoIcon,
            imageVector = MaterialSymbols.Outlined.Info,
            isSupported = { true },
            multiSelect = WeChatMessageContextMenuApi.MultiSelectSupport.Unsupported,
        ) { view, _, _ -> capture(view) }
    )

    private fun capture(view: View) {
        val width = view.width
        val height = view.height
        if (!view.isAttachedToWindow || width <= 0 || height <= 0 || width.toLong() * height > 12_000_000L) {
            showToast("当前消息无法截图")
            return
        }
        val bitmap = try {
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            showToast("内存不足，无法截图")
            return
        } catch (error: RuntimeException) {
            WeLogger.w("MessageScreenshot", "Unable to allocate bitmap", error)
            showToast("截图失败")
            return
        }
        try {
            view.draw(Canvas(bitmap))
        } catch (_: OutOfMemoryError) {
            bitmap.recycle()
            showToast("内存不足，无法截图")
            return
        } catch (error: RuntimeException) {
            bitmap.recycle()
            WeLogger.w("MessageScreenshot", "Unable to draw message", error)
            showToast("截图失败")
            return
        }
        CoroutineScope(Dispatchers.IO).launch {
            val fileName = "wcx_msg_${System.currentTimeMillis()}.png"
            try {
                writeDownloadExport(fileName, "image/png") { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                }
                showToast("已保存到 Download/WCX/$fileName")
            } catch (error: Exception) {
                WeLogger.w("MessageScreenshot", "Unable to save PNG", error)
                showToast("截图保存失败")
            } finally {
                bitmap.recycle()
            }
        }
    }
}
