package com.Johnny.wcx.features.items.chat

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import java.util.Collections
import java.util.WeakHashMap

/** Adjust only the native chat picker's existing sheet. Never wrap or resize the Activity window. */
internal class NativeChatAlbumSheet(
    private val readPercent: () -> Int,
    private val onFirstMatch: (View, Int) -> Unit,
) {
    companion object {
        const val LAYOUT = "com.tencent.mm.libmmui.immersive.ImmersiveActivityPresentationLayout"
        const val PICKER = "com.tencent.mm.plugin.picker.LocalMediaPickerUI"
        const val PROVIDER_KEY = "local_media_picker_feature_provider"
        const val CHAT_PROVIDER = "com.tencent.mm.plugin.picker.scene.chatting.ChattingLocalMediaPickerFeatureProvider"
        private const val NATIVE_HALF = 0.75f
    }

    // Render callbacks run on the UI thread. clear() may also be called while disabling the feature.
    // Keys are independent views; no retained Activity, session identifier or media.
    private val confirmed = Collections.synchronizedMap(WeakHashMap<View, Int>())

    fun clear() = confirmed.clear()

    fun forRender(view: View, native: Float): Float {
        if (native !in NATIVE_HALF..1f || native == 1f) return native
        val owner = activityOf(view.context) ?: return native
        if (owner.javaClass.name != PICKER || owner.isFinishing || owner.isDestroyed) return native
        // 8.0.81 resolves this exact extra as its scene provider. Never read feature arguments,
        // the session token, selected media or another activity's extras.
        if (runCatching { owner.intent?.getStringExtra(PROVIDER_KEY) }.getOrNull() != CHAT_PROVIDER) {
            confirmed.remove(view)
            return native
        }
        val percent = confirmed[view] ?: run {
            // A fresh panel must first demonstrate the verified collapsed endpoint; do not
            // guess a baseline from a transition or resize an unknown host presentation.
            if (native != NATIVE_HALF) return native
            readPercent().coerceIn(40, 90).also {
                confirmed[view] = it
                onFirstMatch(view, it)
            }
        }
        val half = percent / 100f
        // The host renderer passes 0.75 + 0.25 * progress (0..1). Remap that interval,
        // preserving its full-screen endpoint and progress in both animation directions.
        return half + (1f - half) * ((native - NATIVE_HALF) / (1f - NATIVE_HALF))
    }

    private fun activityOf(start: Context): Activity? {
        var current = start
        for (depth in 0 until 12) {
            if (current is Activity) return current
            val next = (current as? ContextWrapper)?.baseContext ?: return null
            if (next === current) return null
            current = next
        }
        return null
    }
}
