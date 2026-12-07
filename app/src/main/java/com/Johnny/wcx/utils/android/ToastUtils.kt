@file:Suppress("NOTHING_TO_INLINE")

package com.Johnny.wcx.utils.android

import android.content.Context
import android.os.Looper
import android.widget.Toast
import com.Johnny.wcx.utils.HostInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun showToast(context: Context, content: String) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        Toast.makeText(context, content, Toast.LENGTH_SHORT).show()
    } else {
        val appContext = context.applicationContext ?: context
        runOnUiThread { showToast(appContext, content) }
    }
}
inline fun showToast(content: String) = showToast(HostInfo.application, content)

suspend inline fun showToastSuspend(context: Context, content: String) = withContext(Dispatchers.Main) {
    showToast(context, content)
}

suspend inline fun showToastSuspend(content: String) = withContext(Dispatchers.Main) {
    showToast(content)
}
