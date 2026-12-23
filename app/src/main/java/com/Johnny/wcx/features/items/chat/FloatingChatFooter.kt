package com.Johnny.wcx.features.items.chat

import android.app.Activity
import android.graphics.Rect
import android.graphics.Outline
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.compose.material3.ListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import com.tencent.mm.ui.chatting.ChattingUI
import dev.ujhhgtg.reflekt.reflekt
import com.Johnny.wcx.dexkit.abc.IResolveDex
import com.Johnny.wcx.dexkit.dsl.dexMethod
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.items.chat.FloatingChatFooter.bottomGapDp
import com.Johnny.wcx.preferences.WePrefs.Companion.prefOption
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.getTopMostActivity
import com.Johnny.wcx.utils.android.runOnUiThread
import java.util.WeakHashMap
import kotlin.math.roundToInt

@Feature(
    name = "悬浮输入框",
    categories = ["聊天"],
    description = "将聊天输入框改为悬浮卡片形式, 带有圆角、阴影和侧边距"
)
object FloatingChatFooter : ClickableFeature(), IResolveDex {

    private const val TAG = "FloatingChatFooter"

    private const val DEFAULT_CORNER_RADIUS = 24
    private const val DEFAULT_SIDE_MARGIN = 12
    private const val DEFAULT_BOTTOM_GAP = 4
    private const val DEFAULT_ELEVATION = 4

    private const val MIN_CORNER_RADIUS = 0
    private const val MAX_CORNER_RADIUS = 32
    private const val MIN_SIDE_MARGIN = 0
    private const val MAX_SIDE_MARGIN = 32
    private const val MIN_BOTTOM_GAP = 0
    private const val MAX_BOTTOM_GAP = 24
    private const val MIN_ELEVATION = 0
    private const val MAX_ELEVATION = 16

    private var cornerRadiusDp by prefOption("floating_chat_footer_corner_radius", DEFAULT_CORNER_RADIUS)
    private var sideMarginDp by prefOption("floating_chat_footer_side_margin", DEFAULT_SIDE_MARGIN)
    private var bottomGapDp by prefOption("floating_chat_footer_bottom_gap", DEFAULT_BOTTOM_GAP)
    private var elevationDp by prefOption("floating_chat_footer_elevation", DEFAULT_ELEVATION)

    /**
     * Locates ChatFooter.refreshBottomHeight() by the unique log string WeChat emits at the
     * start of the method. The intentional typo "keyborPx" is WeChat's own, copied faithfully.
     */
    private val methodRefreshBottomHeight by dexMethod(allowFailure = true) {
        searchPackages("com.tencent.mm.pluginsdk.ui.chat")
        matcher {
            usingEqStrings("MicroMsg.ChatFooter", "[refreshBottomHeight] keyborPx:%d")
            returnType = "void"
        }
    }

    private data class LayoutTrace(val signatures: MutableMap<String, String> = mutableMapOf(), var count: Int = 0)
    private val layoutTraces = WeakHashMap<ChatFooter, LayoutTrace>()
    private data class BottomGapState(val baseMargin: Int, val adjustedMargin: Int)
    private val bottomGapStates = WeakHashMap<ChatFooter, BottomGapState>()

    override fun onEnable() {
        layoutTraces.clear()
        WeLogger.i(TAG, "layout-diag-v1 enabled: side=${sideMarginDp}dp gap=${bottomGapDp}dp corner=${cornerRadiusDp}dp")
        val reflekt = ChatFooter::class.reflekt()

        // Cover constructor overloads without requiring one specific signature.
        ChatFooter::class.java.declaredConstructors.forEach { constructor ->
            constructor.hookAfter {
                if (configuredEnabled) applyDrawingStyle(thisObject as ChatFooter)
            }
        }

        reflekt.firstMethodOrNull {
            name = "onAttachedToWindow"
            superclass()
        }?.hookAfter {
            val footer = thisObject as? ChatFooter ?: return@hookAfter
            if (!configuredEnabled) return@hookAfter
            applyDrawingStyle(footer)
            applySideMargins(footer)
            logLayout(footer, "layout/attach/resume")
        }

        // Existing/preloaded chat views may have been constructed and attached before
        // the switch was enabled. Reconcile on layout, including inherited overrides.
        reflekt.firstMethodOrNull {
            name = "onLayout"
            superclass()
        }?.hookAfter {
            val footer = thisObject as? ChatFooter ?: return@hookAfter
            if (!configuredEnabled) return@hookAfter
            applyDrawingStyle(footer)
            applySideMargins(footer)
            logLayout(footer, "layout/attach/resume")
        } ?: WeLogger.w(TAG, "ChatFooter.onLayout unavailable; using constructor/attach hooks")

        // A version-specific gap adjustment must not disable the base card styling.
        // Validate the actual method rather than the shared delegate's placeholder flag.
        val refresh = runCatching { methodRefreshBottomHeight.method }.getOrNull()
        val gapSupported = refresh != null && refresh.returnType == Void.TYPE &&
            ChatFooter::class.java.isAssignableFrom(refresh.declaringClass)
        if (gapSupported) {
            WeLogger.i(TAG, "layout-diag-v1 refresh hook: ${refresh.declaringClass.name}.${refresh.name}")
            refresh.hookAfter {
                val footer = thisObject as? ChatFooter ?: return@hookAfter
                if (configuredEnabled) {
                    val before = (footer.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin
                    applyBottomGap(footer)
                    logLayout(footer, "refresh bottomBefore=$before")
                }
            }
        } else {
            WeLogger.w(TAG, "refreshBottomHeight unavailable; bottom gap skipped, card styling retained")
        }

        ChattingUI::class.reflekt().firstMethodOrNull {
            name = "onResume"
            superclass()
        }?.hookAfter {
            val activity = thisObject as? ChattingUI ?: return@hookAfter
            if (!configuredEnabled) return@hookAfter
            val footer = findChatFooter(activity, visibleOnly = true) ?: return@hookAfter
            applyDrawingStyle(footer)
            applySideMargins(footer)
            if (gapSupported) applyBottomGap(footer)
            logLayout(footer, "layout/attach/resume")
        }
        runOnUiThread {
            if (!isActive || !configuredEnabled) return@runOnUiThread
            val activity = getTopMostActivity() ?: return@runOnUiThread
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            runCatching {
                val footer = findChatFooter(activity, visibleOnly = true) ?: return@runCatching
                applyDrawingStyle(footer)
                applySideMargins(footer)
                // A preloaded footer may not refresh the keyboard margin again until the next tap.
                if (gapSupported) applyBottomGap(footer)
            }.onFailure { WeLogger.w(TAG, "Late floating footer attach failed", it) }
        }
    }

    /** Temporary bounded geometry trace; never includes messages, input text or contacts. */
    private fun logLayout(footer: ChatFooter, source: String) {
        if (footer.width <= 0 || footer.height <= 0) return
        val trace = layoutTraces.getOrPut(footer) { LayoutTrace() }
        if (trace.count >= 16) return
        val visible = Rect()
        val hasVisibleRect = footer.getLocalVisibleRect(visible)
        val frame = Rect()
        footer.getWindowVisibleDisplayFrame(frame)
        val location = IntArray(2)
        footer.getLocationOnScreen(location)
        val lp = footer.layoutParams as? ViewGroup.MarginLayoutParams
        val children = (0 until footer.childCount.coerceAtMost(8)).joinToString(";") { index ->
            val child = footer.getChildAt(index)
            "${child.javaClass.simpleName}:${child.visibility},${child.top}..${child.bottom},h=${child.height}"
        }
        val signature = "size=${footer.width}x${footer.height} screenY=${location[1]} " +
            "visible=$hasVisibleRect:${visible.top}..${visible.bottom} windowBottom=${frame.bottom} " +
            "parentH=${(footer.parent as? View)?.height} margin=${lp?.leftMargin},${lp?.rightMargin},${lp?.bottomMargin} " +
            "paddingBottom=${footer.paddingBottom} outlineBottom=${(footer.outlineProvider as? FloatingOutline)?.height()} children=[$children]"
        // Separate refresh from layout so the trace confirms whether the gap hook ran.
        val key = source.substringBefore(' ')
        if (signature == trace.signatures[key]) return
        trace.signatures[key] = signature
        trace.count++
        WeLogger.i(TAG, "layout-diag-v1 #${trace.count} $source $signature")
    }

    // WeChat can slide the whole footer upward while retaining the negative keyboard
    // margin. Its measured height and layout bounds need not change during that slide.
    private class FloatingOutline(private val footer: ChatFooter) : ViewOutlineProvider(),
        View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
        private val visible = Rect()
        private var lastHeight = 0
        private var observing = false

        init {
            footer.addOnAttachStateChangeListener(this)
            if (footer.isAttachedToWindow) onViewAttachedToWindow(footer)
        }

        override fun onViewAttachedToWindow(v: View) {
            if (observing) return
            observing = true
            v.viewTreeObserver.addOnPreDrawListener(this)
        }

        override fun onViewDetachedFromWindow(v: View) {
            observing = false
            v.viewTreeObserver.removeOnPreDrawListener(this)
        }

        override fun onPreDraw(): Boolean {
            if (footer.outlineProvider !== this) {
                onViewDetachedFromWindow(footer)
                footer.removeOnAttachStateChangeListener(this)
            } else if (footer.isShown && height() != lastHeight) {
                footer.invalidateOutline()
            }
            return true
        }

        fun height(): Int {
            val full = footer.height.coerceAtLeast(1)
            val margin = baseBottomMargin(footer)
            val row = full + margin
            if (row !in 1 until full) return full
            if (!footer.getLocalVisibleRect(visible)) return row
            val gap = (footer.layoutParams as ViewGroup.MarginLayoutParams).bottomMargin - margin
            // The bottom gap also brings a strip of the hidden panel on screen.
            return if (visible.bottom >= full) full else (visible.bottom - gap).coerceIn(row, full)
        }

        override fun getOutline(view: View, outline: Outline) {
            lastHeight = height()
            val r = view.resources.displayMetrics.density * cornerRadiusDp
            outline.setRoundRect(0, 0, view.width.coerceAtLeast(1), lastHeight, r)
        }
    }

    private fun baseBottomMargin(footer: ChatFooter): Int {
        val current = (footer.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: return 0
        val previous = bottomGapStates[footer]
        return if (previous != null && current == previous.adjustedMargin) previous.baseMargin else current
    }

    /** Sets the outline provider, corner clipping, and elevation — all drawing properties
     *  that don't require LayoutParams. Safe to call from the constructor hook. */
    private fun applyDrawingStyle(footer: ChatFooter) {
        val density = footer.resources.displayMetrics.density
        if (footer.outlineProvider !is FloatingOutline) {
            footer.outlineProvider = FloatingOutline(footer)
        }
        footer.clipToOutline = true
        val elevationPx = elevationDp * density
        if (footer.elevation != elevationPx) footer.elevation = elevationPx
        footer.invalidateOutline()
    }

    /** Applies left/right margins so the footer appears as a floating card inset from the
     *  screen edges. Called from onAttachedToWindow where LayoutParams is guaranteed non-null. */
    private fun applySideMargins(footer: ChatFooter) {
        val lp = footer.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val sideMarginPx = (sideMarginDp * footer.resources.displayMetrics.density).toInt()
        if (lp.leftMargin == sideMarginPx && lp.rightMargin == sideMarginPx) return
        lp.leftMargin = sideMarginPx
        lp.rightMargin = sideMarginPx
        footer.requestLayout()
        WeLogger.d(TAG, "applied side margins: side=${sideMarginDp}dp")
    }

    /**
     * WeChat's refreshBottomHeight sets bottomMargin = –keyboardHeight so the footer
     * rides flush against the IME top. We add [bottomGapDp] to lift it slightly so the
     * bottom rounded corners are visible above the keyboard surface.
     *
     * Use the host margin before our last adjustment; repeated callbacks must not stack gaps.
     * Skip positive host margins, which belong to a different positioning mode.
     */
    private fun applyBottomGap(footer: ChatFooter) {
        val lp = footer.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val baseMargin = baseBottomMargin(footer)
        if (baseMargin > 0) {
            bottomGapStates.remove(footer)
            return
        }
        val gapPx = (bottomGapDp * footer.resources.displayMetrics.density).toInt()
        val adjusted = baseMargin + gapPx
        bottomGapStates[footer] = BottomGapState(baseMargin, adjusted)
        if (lp.bottomMargin != adjusted) {
            lp.bottomMargin = adjusted
            footer.requestLayout()
        }
        footer.invalidateOutline()
    }

    /** Walks the view hierarchy of [activity] to find the ChatFooter instance. */
    internal fun findChatFooter(activity: Activity, visibleOnly: Boolean = false): ChatFooter? {
        val root = activity.window?.decorView ?: return null
        return findChatFooterInView(root, visibleOnly)
    }

    private fun findChatFooterInView(view: View, visibleOnly: Boolean): ChatFooter? {
        if (visibleOnly && (!view.isAttachedToWindow || view.visibility != View.VISIBLE)) return null
        if (view is ChatFooter) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val result = findChatFooterInView(view.getChildAt(i), visibleOnly)
                if (result != null) return result
            }
        }
        return null
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var cornerInput by remember { mutableFloatStateOf(cornerRadiusDp.toFloat()) }
            var sideInput by remember { mutableFloatStateOf(sideMarginDp.toFloat()) }
            var gapInput by remember { mutableFloatStateOf(bottomGapDp.toFloat()) }
            var elevInput by remember { mutableFloatStateOf(elevationDp.toFloat()) }

            AlertDialogContent(
                title = { Text("悬浮输入框") },
                text = {
                    DefaultColumn {
                        ListItem(
                            headlineContent = { Text("圆角半径: ${cornerInput.roundToInt()} dp") },
                            supportingContent = {
                                Slider(
                                    value = cornerInput,
                                    onValueChange = { cornerInput = it },
                                    valueRange = MIN_CORNER_RADIUS.toFloat()..MAX_CORNER_RADIUS.toFloat(),
                                    steps = MAX_CORNER_RADIUS - MIN_CORNER_RADIUS - 1
                                )
                            }
                        )
                        ListItem(
                            headlineContent = { Text("侧边距: ${sideInput.roundToInt()} dp") },
                            supportingContent = {
                                Slider(
                                    value = sideInput,
                                    onValueChange = { sideInput = it },
                                    valueRange = MIN_SIDE_MARGIN.toFloat()..MAX_SIDE_MARGIN.toFloat(),
                                    steps = MAX_SIDE_MARGIN - MIN_SIDE_MARGIN - 1
                                )
                            }
                        )
                        ListItem(
                            headlineContent = { Text("底部间距: ${gapInput.roundToInt()} dp") },
                            supportingContent = {
                                Slider(
                                    value = gapInput,
                                    onValueChange = { gapInput = it },
                                    valueRange = MIN_BOTTOM_GAP.toFloat()..MAX_BOTTOM_GAP.toFloat(),
                                    steps = MAX_BOTTOM_GAP - MIN_BOTTOM_GAP - 1
                                )
                            }
                        )
                        ListItem(
                            headlineContent = { Text("阴影强度: ${elevInput.roundToInt()} dp") },
                            supportingContent = {
                                Slider(
                                    value = elevInput,
                                    onValueChange = { elevInput = it },
                                    valueRange = MIN_ELEVATION.toFloat()..MAX_ELEVATION.toFloat(),
                                    steps = MAX_ELEVATION - MIN_ELEVATION - 1
                                )
                            }
                        )
                    }
                },
                dismissButton = { TextButton(onDismiss) { Text("取消") } },
                confirmButton = {
                    Button(onClick = {
                        cornerRadiusDp = cornerInput.roundToInt()
                        sideMarginDp = sideInput.roundToInt()
                        bottomGapDp = gapInput.roundToInt()
                        elevationDp = elevInput.roundToInt()
                        onDismiss()
                    }) { Text("确定") }
                }
            )
        }
    }
}

