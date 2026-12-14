package com.Johnny.wcx.features.ai

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.Johnny.wcx.ai.AiTool
import com.Johnny.wcx.siwc.SiwcEntry
import com.Johnny.wcx.siwc.SiwcTextTask
import com.Johnny.wcx.utils.android.showToast

/** No chat source can be passed to the protected text page, even from a message menu. */
internal object AiForegroundText {
    fun open(context: Context, account: String, task: SiwcTextTask) {
        if (!AiConfig.isMasterEnabled || AiConfig.manualRoute(task.use, account)?.kind != AiConfig.ManualKind.CHATGPT) {
            showToast(context, "账号或手动模型已变化，请重新打开")
            return
        }
        val activity = findActivity(context)
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            showToast(context, "请从前台重新打开 WCX1")
            return
        }
        SiwcEntry.openTextTask(activity, task)
    }

    private tailrec fun findActivity(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> {
            val base = context.baseContext
            if (base == null || base === context) null else findActivity(base)
        }
        else -> null
    }
}

/** Tools requiring live data, image input or structured write-back retain their original API path. */
internal fun AiTool.textTask(): SiwcTextTask? = when (this) {
    AiTool.CHAT_SUMMARY -> SiwcTextTask.CHAT_SUMMARY
    AiTool.CHAT_TODAY -> SiwcTextTask.CHAT_TODAY
    AiTool.TODO -> SiwcTextTask.TODO
    AiTool.REPLY -> SiwcTextTask.REPLY
    AiTool.MINUTES -> SiwcTextTask.MINUTES
    AiTool.ANNOUNCEMENT -> SiwcTextTask.ANNOUNCEMENT
    AiTool.POLISH -> SiwcTextTask.POLISH
    AiTool.LONG_TEXT -> SiwcTextTask.LONG_TEXT
    AiTool.MOMENTS_COPY -> SiwcTextTask.MOMENTS_COPY
    AiTool.DAILY_REPORT -> SiwcTextTask.DAILY_REPORT
    else -> null
}
