package com.Johnny.wcx.utils

import android.view.View
import android.view.ViewTreeObserver
import java.util.WeakHashMap

/** One registration per view per feature, on the UI thread. */
internal class AttachedLayoutListener {
    private val installed = WeakHashMap<View, Boolean>()

    fun bind(view: View, action: () -> Unit) {
        if (installed.put(view, true) != null) return
        val listener = ViewTreeObserver.OnGlobalLayoutListener { action() }
        val attachment = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                v.viewTreeObserver.addOnGlobalLayoutListener(listener)
            }

            override fun onViewDetachedFromWindow(v: View) {
                v.viewTreeObserver.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(listener)
            }
        }
        view.addOnAttachStateChangeListener(attachment)
        if (view.isAttachedToWindow) attachment.onViewAttachedToWindow(view)
    }
}
