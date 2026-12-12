package com.Johnny.wcx.features.items.chat

import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.Johnny.wcx.dexkit.abc.IResolveDex
import com.Johnny.wcx.dexkit.dsl.dexMethod
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.utils.WeLogger
import org.luckypray.dexkit.DexKitBridge

@Feature(name = "自动查看原图", categories = ["聊天"], description = "在打开图片和视频时自动点击查看原图")
object AutoViewOriginalMedia : SwitchFeature(), IResolveDex {

    private const val TAG = "AutoViewOriginalMedia"
    private val BUTTON_KEYWORDS = listOf("查看原图", "Full Image", "查看原视频", "Original quality")
    private var lastGallery = java.lang.ref.WeakReference<Activity>(null)
    private var lastScanAt = 0L
    private var lastClickAt = 0L

    private val methodSetImageHdImgBtnVisibility by dexMethod()
    private val methodCheckNeedShowOriginVideoBtn by dexMethod()

    override fun resolveDex(dexKit: DexKitBridge) {
        val results = dexKit.findMethod {
            matcher {
                declaredClass = "com.tencent.mm.ui.chatting.gallery.ImageGalleryUI"
                usingEqStrings("setHdImageActionDownloadable")
            }
        }.ifEmpty {
            dexKit.findMethod {
                matcher {
                    declaredClass = "com.tencent.mm.ui.chatting.gallery.ImageGalleryUI"
                    usingEqStrings("setImageHdImgBtnVisibility")
                }
            }
        }
        // 原实现用 single()：results 为空抛 NoSuchElementException、多结果抛 IllegalArgumentException，
        // 均发生在 resolveDex 阶段且无兜底。改为空安全、多候选取首个。
        results.firstOrNull()?.let { methodSetImageHdImgBtnVisibility.setDescriptor(it) }
            ?: methodSetImageHdImgBtnVisibility.setPlaceholderDescriptor()

        methodCheckNeedShowOriginVideoBtn.find(dexKit, allowFailure = true) {
            matcher {
                declaredClass = "com.tencent.mm.ui.chatting.gallery.ImageGalleryUI"
                usingEqStrings("checkNeedShowOriginVideoBtn")
            }
        }
    }

    override fun onEnable() {
        // 8.0.81 保留原方法但不再调用。仅在预览页恢复时补查，退出或关闭后不再点击。
        Activity::class.java.getDeclaredMethod("onResume").hookAfter {
            val activity = thisObject as? Activity ?: return@hookAfter
            if (activity.javaClass.name != "com.tencent.mm.ui.chatting.gallery.ImageGalleryUI") return@hookAfter
            val decor = activity.window.decorView
            decor.post {
                if (!scan(activity)) decor.postDelayed({ scan(activity) }, 800L)
            }
        }

        listOf(
            methodSetImageHdImgBtnVisibility,
            methodCheckNeedShowOriginVideoBtn
        ).forEach { method ->
            if (method.isPlaceholder) {
                WeLogger.w(TAG, "原图按钮锚点未解析，跳过此挂点")
                return@forEach
            }

            method.hookAfter {
                val activity = thisObject as? Activity ?: return@hookAfter
                scan(activity)
            }
        }
    }

    private fun scan(activity: Activity): Boolean {
        if (!isActive || activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus()) return false
        if (lastGallery.get() !== activity) {
            lastGallery = java.lang.ref.WeakReference(activity)
            lastClickAt = 0L
            lastScanAt = 0L
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastClickAt < 1200L) return true
        if (now - lastScanAt < 250L) return false
        lastScanAt = now
        val clicked = runCatching { clickOriginalButton(activity.window.decorView) }.getOrDefault(false)
        if (clicked) lastClickAt = now
        return clicked
    }

    /** 只扫描当前图片预览页的可见视图，最多 400 节点；不触碰其他页面。 */
    private fun clickOriginalButton(root: View): Boolean {
        var visited = 0
        fun walk(view: View): Boolean {
            if (++visited > 400 || !view.isShown || view.alpha <= 0f) return false
            if (view is TextView) {
                val label = view.text?.toString()?.trim().orEmpty()
                if (BUTTON_KEYWORDS.any { label.startsWith(it, ignoreCase = true) }) {
                    val target = if (view.isClickable) view else
                        (view.parent as? View)?.takeIf { it.isClickable && it.isShown }
                    if (target != null && target.isEnabled && view.getGlobalVisibleRect(android.graphics.Rect()) &&
                        target.performClick()) return true
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    if (walk(view.getChildAt(index))) return true
                }
            }
            return false
        }
        return walk(root)
    }
}
