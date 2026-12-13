package com.Johnny.wcx.features.items.chat

import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.Johnny.wcx.features.api.ui.WeChatInputBarApi
import com.Johnny.wcx.utils.android.showToast
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/** An ephemeral, non-focusable editor affordance. No draft text is stored in preferences or logs. */
internal class TranslationUndo private constructor(
    private val target: TranslationTarget,
    private val original: String,
    private val replacement: String,
) : View.OnAttachStateChangeListener, WeChatInputBarApi.IInputBarListener {
    private val footer = requireNotNull(target.draft)
    private val expires = SystemClock.uptimeMillis() + 8_000
    private var popup: PopupWindow? = null
    private var closed = false

    companion object {
        private var active: WeakReference<TranslationUndo>? = null

        fun dismissActive() = active?.get()?.close() ?: Unit

        fun offer(target: TranslationTarget, original: String, replacement: String) {
            dismissActive()
            val undo = TranslationUndo(target, original, replacement)
            active = WeakReference(undo)
            // Observe immediately, even before the dialog has finished dismissing.
            undo.footer.addOnAttachStateChangeListener(undo)
            WeChatInputBarApi.addListener(undo)
            if (!undo.footer.post(undo.tick)) undo.close()
        }
    }

    private fun valid(): Boolean = !closed && SystemClock.uptimeMillis() < expires &&
        target.current() && target.read() == replacement

    private val tick = object : Runnable {
        override fun run() {
            if (!valid()) return close()
            if (popup == null && runCatching { show() }.isFailure) {
                close()
                showToast(footer.context, "已替换到输入框，未发送")
                return
            }
            if (!closed && !footer.postDelayed(this, 500)) close()
        }
    }

    // Even an edit followed by retyping exactly the same replacement invalidates the undo.
    override fun onTextChanged(chatFooter: ChatFooter, text: String) {
        if (chatFooter === footer && text != replacement) close()
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) = close()

    private fun close() {
        if (closed) return
        closed = true
        if (active?.get() === this) active = null
        footer.removeCallbacks(tick)
        footer.removeOnAttachStateChangeListener(this)
        WeChatInputBarApi.removeListener(this)
        popup?.let { it.setOnDismissListener(null); runCatching { it.dismiss() } }
        popup = null
    }

    private fun undo() {
        val allowed = valid()
        close()
        if (allowed && !target.replace(replacement, original)) {
            showToast(footer.context, "输入框已变化，请检查当前草稿")
        }
    }

    private fun show() {
        val context = footer.context
        val resources = context.resources
        val dark = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
        val inset = dp(12)
        val width = footer.width - inset * 2
        check(width > dp(96))
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isSaveEnabled = false
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (dark) 0xFF1C335B.toInt() else 0xFFDFEBFF.toInt())
            }
            addView(TextView(context).apply {
                text = "✓  已替换到输入框，未发送"
                setTextColor(if (dark) 0xFFE1EAFF.toInt() else 0xFF284775.toInt())
                setPadding(inset, dp(6), 0, dp(6))
                textSize = 13f
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(TextView(context).apply {
                text = "撤销"
                contentDescription = "撤销翻译，恢复原草稿"
                setTextColor(if (dark) 0xFFA9C7FF.toInt() else 0xFF104FD2.toInt())
                setPadding(inset, 0, inset, 0)
                gravity = Gravity.CENTER
                minHeight = dp(48)
                minWidth = dp(56)
                textSize = 14f
                setOnClickListener { undo() }
            })
        }
        bar.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        val window = PopupWindow(bar, width, bar.measuredHeight, false)
        popup = window
        window.setOnDismissListener { close() }
        window.inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        window.showAsDropDown(footer, inset, -footer.height - bar.measuredHeight - dp(4))
    }
}
