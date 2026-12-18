package com.Johnny.wcx.features.items.chat

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Checkable
import android.widget.TextView
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.utils.HostInfo
import com.Johnny.wcx.utils.WeLogger
import dev.ujhhgtg.reflekt.utils.toClass
import java.util.WeakHashMap

@Feature(name = "自动启用发送原图", categories = ["聊天"], description = "发送多媒体时自动勾选发送原图选项")
object AutoEnableNoCompressOnSendMedia : SwitchFeature() {
    private const val TAG = "AutoEnableNoCompress"
    private val previewPages = setOf(
        "com.tencent.mm.plugin.gallery.ui.AlbumPreviewUI",
        "com.tencent.mm.plugin.gallery.ui.ImagePreviewUI",
    )
    private val originalLabels = setOf("原图", "原圖", "original", "original image", "send original")
    private val handler = Handler(Looper.getMainLooper())
    private val pending = WeakHashMap<Activity, Runnable>()
    private val handled = WeakHashMap<Activity, Boolean>()
    private var callbacks: Application.ActivityLifecycleCallbacks? = null

    private fun isChatPreview(activity: Activity): Boolean =
        activity.javaClass.name in previewPages &&
            activity.intent?.getIntExtra("query_source_type", -1) in setOf(3, 12)

    private val nativeOriginal = NativeChatOriginalDefault()

    /**
     * 8.0.80/81's chat-only feature provider reads this default once when it builds a picker
     * session. The grid and photo preview then render that session's live state. In particular,
     * the WeCheckBox has a separate label and no independent click handler, so forcing that view
     * would not be equivalent. No click, selection, send, or permission API is invoked here.
     */
    private fun installNativeOriginalDefault() {
        if (HostInfo.versionCode !in setOf(3220L, 3240L)) return
        runCatching {
            val scenario = "com.tencent.mm.plugin.picker.scene.chatting."
            val provider = (scenario + "ChattingLocalMediaPickerFeatureProvider").toClass()
            val arguments = (scenario + "ChattingLocalMediaPickerFeatureArguments").toClass()
            val argumentsInterface = "com.tencent.mm.plugin.picker.api.LocalMediaPickerFeatureArguments".toClass()
            check(argumentsInterface.isAssignableFrom(arguments))
            val initial = arguments.getDeclaredMethod("getInitialSendOriginal")
            check(initial.returnType == Boolean::class.javaPrimitiveType)
            val create = provider.declaredMethods.single {
                it.name == "createFeatures" && it.parameterCount == 2 &&
                    it.parameterTypes[1] == argumentsInterface &&
                    it.returnType == List::class.java
            }

            // Register cleanup first and enter last so a partial install cannot open a scope.
            create.hookAfter { nativeOriginal.leave() }
            initial.hookAfter {
                if (isActive && result == false && nativeOriginal.appliesTo(thisObject)) {
                    result = true
                    WeLogger.i(TAG, "Native chat picker original quality default enabled")
                }
            }
            create.hookBefore {
                nativeOriginal.enter(args.getOrNull(1)?.takeIf { it.javaClass === arguments })
            }
        }.onFailure { WeLogger.w(TAG, "Native chat original quality default unavailable", it) }
    }

    override fun onEnable() {
        installNativeOriginalDefault()
        previewPages.forEach { page ->
            runCatching {
                page.toClass().hookBeforeOnCreate {
                    val activity = thisObject as? Activity ?: return@hookBeforeOnCreate
                    val intent = activity.intent ?: return@hookBeforeOnCreate
                    // Preserve the original route, but add the newer key only on known chat pages.
                    intent.putExtra("send_raw_img", true)
                    if (isChatPreview(activity)) intent.putExtra("key_send_raw_image", true)
                }
            }.onFailure { WeLogger.w(TAG, "Preview hook unavailable: $page", it) }
        }
        val listener = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                if (isChatPreview(activity)) schedule(activity)
            }
            override fun onActivityPaused(activity: Activity) { cancel(activity) }
            override fun onActivityDestroyed(activity: Activity) {
                cancel(activity)
                handled.remove(activity)
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        }
        HostInfo.application.registerActivityLifecycleCallbacks(listener)
        callbacks = listener
    }

    override fun onDisable() {
        callbacks?.let { HostInfo.application.unregisterActivityLifecycleCallbacks(it) }
        callbacks = null
        handler.post {
            pending.values.forEach { handler.removeCallbacks(it) }
            pending.clear()
            handled.clear()
        }
    }

    private fun cancel(activity: Activity) { pending.remove(activity)?.let { handler.removeCallbacks(it) } }

    private fun schedule(activity: Activity) {
        cancel(activity)
        if (handled[activity] == true) return
        val initial = detectOriginal(activity.window?.decorView)
        if (initial?.isChecked == true) {
            handled[activity] = true
            return
        }
        val work = object : Runnable {
            private var remainingProbes = 20

            override fun run() {
                if (pending[activity] !== this) return
                if (!isActive || activity.isFinishing || activity.isDestroyed || !isChatPreview(activity)) {
                    pending.remove(activity)
                    return
                }
                val checkable = if (activity.hasWindowFocus()) detectOriginal(activity.window?.decorView) else null
                if (checkable == null) {
                    // Selecting the first photo can enable Original without another Activity resume.
                    if (--remainingProbes > 0) handler.postDelayed(this, 500)
                    else pending.remove(activity)
                    return
                }
                pending.remove(activity)
                // Touch the explicit original checkbox at most once per picker instance.
                // Never touch the photo grid, preview button or send button.
                handled[activity] = true
                if (!checkable.isChecked && (checkable as View).performClick() && checkable.isChecked) {
                    WeLogger.i(TAG, "Original checkbox verified checked")
                }
            }
        }
        pending[activity] = work
        handler.postDelayed(work, 300)
    }

    private fun detectOriginal(root: View?): Checkable? {
        if (root == null) return null
        val matches = ArrayList<Checkable>(2)
        var nodes = 0
        fun scan(view: View, depth: Int) {
            if (matches.size > 1 || depth > 20 || nodes++ >= 2048 || !view.isShown) return
            if (view is Checkable && view.isEnabled && view.isClickable) {
                val text = (view as? TextView)?.text?.toString()?.trim()?.lowercase()
                val description = view.contentDescription?.toString()?.trim()?.lowercase()
                if (text in originalLabels || description in originalLabels) matches.add(view)
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) scan(view.getChildAt(i), depth + 1)
        }
        scan(root, 0)
        return if (nodes >= 2048) null else matches.singleOrNull()
    }
}
