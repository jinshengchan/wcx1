// Adapted from AARCNoa/zhiyou, GroupDigestEntry.kt at 59f9083. SPDX-License-Identifier: GPL-3.0-only
package com.Johnny.wcx.features.items.ai

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.activity.settings.ai.showAiOverview
import com.Johnny.wcx.ai.AiFriendEvents
import com.Johnny.wcx.ai.AiProfileStore
import com.Johnny.wcx.ai.group.GroupDigestStore
import com.Johnny.wcx.features.items.beautify.HomeSidePanelFeature
import com.Johnny.wcx.ui.style.WxPalette
import com.Johnny.wcx.ui.utils.InjectedUiTheme
import com.Johnny.wcx.ui.utils.LifecycleOwnerProvider
import com.Johnny.wcx.ui.utils.setLifecycleOwner
import com.Johnny.wcx.utils.WeLogger
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Article
import com.Johnny.wcx.utils.android.getTopMostActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Launcher decor overlay, limited to the space immediately beside the search action. */
internal object GroupDigestEntry : Application.ActivityLifecycleCallbacks {
    private const val TAG = "GroupDigestEntry"
    private const val ENTRY_KEY = "ai_workbench_home_group_entry"
    var entryEnabled: Boolean
        get() = WePrefs.getBoolOrDef(ENTRY_KEY, true)
        set(value) { WePrefs.putBool(ENTRY_KEY, value) }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var application: Application? = null
    private var host: Activity? = null
    private var entry: ComposeView? = null

    fun register(app: Application) {
        mainHandler.post {
            if (application == null) {
                app.registerActivityLifecycleCallbacks(this)
                application = app
                getTopMostActivity()?.let(::onActivityResumed)
            }
        }
    }

    fun unregister() {
        mainHandler.post {
            application?.unregisterActivityLifecycleCallbacks(this)
            application = null
            detach()
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity.javaClass.name != "com.tencent.mm.ui.LauncherUI") return
        if (activity.isFinishing || activity.isDestroyed) return
        if (host === activity && entry?.parent != null) return
        runCatching { attach(activity) }.onFailure { error ->
            WeLogger.e(TAG, "Failed to attach the AI overview entry", error)
            runCatching { detach() }
        }
    }

    private fun attach(activity: Activity) {
        detach()
        val decor = activity.window.decorView as? FrameLayout ?: return
        val owner = LifecycleOwnerProvider.getOrCreate(activity)
        if (decor.findViewTreeLifecycleOwner() == null) decor.setViewTreeLifecycleOwner(owner)
        if (decor.findViewTreeViewModelStoreOwner() == null) decor.setViewTreeViewModelStoreOwner(owner)
        if (decor.findViewTreeSavedStateRegistryOwner() == null) decor.setViewTreeSavedStateRegistryOwner(owner)
        val view = ComposeView(activity)
        view.setLifecycleOwner(owner)
        view.isSaveEnabled = false
        view.visibility = View.GONE
        view.setContent {
            var unread by remember { mutableIntStateOf(0) }
            var visibleAccount by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(activity) {
                while (true) {
                    val account = if (isVisible(activity, decor)) GroupDigestStore.accountId() else null
                    val count = if (account != null) withContext(Dispatchers.IO) {
                        if (GroupDigestStore.hasEnabledGroup(account) || AiProfileStore.hasReadyAutoReply(account)) {
                            GroupDigestStore.unreadTotal(account) + AiFriendEvents.unreadTotal(account)
                        } else null
                    } else null
                    visibleAccount = account?.takeIf {
                        count != null && it == GroupDigestStore.accountId() && isVisible(activity, decor)
                    }
                    view.visibility = if (visibleAccount != null) View.VISIBLE else View.GONE
                    unread = if (visibleAccount != null) count ?: 0 else 0
                    delay(500)
                }
            }
            InjectedUiTheme {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    IconButton(
                        onClick = {
                            if (visibleAccount != null && visibleAccount == GroupDigestStore.accountId() &&
                                isVisible(activity, decor)
                            ) showAiOverview(activity)
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Icon(
                            MaterialSymbols.Outlined.Article,
                            contentDescription = if (unread == 0) "AI 总览" else "AI 总览，$unread 条未读",
                            tint = WxPalette.textPrimary(),
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    if (unread > 0) {
                        Badge(
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 3.dp, end = 3.dp),
                            containerColor = WxPalette.Danger,
                            contentColor = Color.White,
                        ) {
                            Text(if (unread > 9) "9+" else unread.toString(), fontSize = 9.sp)
                        }
                    }
                }
            }
        }
        val density = activity.resources.displayMetrics.density
        val size = (48 * density).roundToInt()
        val statusId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusHeight = if (statusId == 0) 0 else activity.resources.getDimensionPixelSize(statusId)
        val toolbarAttrs = activity.obtainStyledAttributes(intArrayOf(android.R.attr.actionBarSize))
        val toolbarHeight = try {
            toolbarAttrs.getDimensionPixelSize(0, (56 * density).roundToInt())
        } finally {
            toolbarAttrs.recycle()
        }
        val params = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply {
            topMargin = statusHeight + (toolbarHeight - size) / 2
            marginEnd = (96 * density).roundToInt()
        }
        host = activity
        entry = view
        decor.addView(view, params)
    }

    private fun isVisible(activity: Activity, decor: FrameLayout): Boolean =
        AiConfig.isMasterEnabled && entryEnabled && activity.hasWindowFocus() &&
            decor.findViewWithTag<View>("home_side_panel_overlay") == null &&
            HomeSidePanelFeature.isHomePageActive(activity)

    private fun detach() {
        val view = entry
        entry = null
        host = null
        (view?.parent as? ViewGroup)?.removeView(view)
    }

    override fun onActivityPaused(activity: Activity) {
        if (host === activity) detach()
    }

    override fun onActivityDestroyed(activity: Activity) {
        if (host === activity) detach()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
}
