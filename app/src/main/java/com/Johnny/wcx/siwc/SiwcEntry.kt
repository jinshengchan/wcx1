package com.Johnny.wcx.siwc

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import com.Johnny.wcx.constants.PackageNames
import com.Johnny.wcx.utils.android.showToast

/**
 * Only this launcher runs in WeChat. The alias deliberately lives outside the prefix matched by
 * ActivityProxy.shouldProxy: a normal module class name would run *inside WeChat* instead.
 * A non-negative request code lets Android attest the caller; the Activity never returns a result.
 */
internal object SiwcEntry {
    const val ALIAS = "com.Johnny.siwc.WcxChatEntry"
    const val EXTRA_MESSAGE = "wcx.selected.text"
    const val EXTRA_ENABLED = "wcx.assistant.enabled"
    const val EXTRA_TASK = "wcx.text.task"
    const val EXTRA_MODEL_USE = "wcx.model.use"
    const val EXTRA_SAVED_MODEL = "wcx.saved.model"
    const val EXTRA_PICKER_NONCE = "wcx.picker.nonce"
    enum class Page(val title: String) {
        ACCOUNT("ChatGPT 账号"), CONNECTION("测试连接"), SAMPLE("发送测试消息"), MANUAL("ChatGPT 手动回复"),
        MODEL("选择 ChatGPT 模型"), TEXT_TASK("ChatGPT 手动文字工具")
    }

    fun open(activity: Activity, page: Page, enabled: Boolean, text: String? = null): Boolean =
        page != Page.TEXT_TASK && launch(activity, page, enabled, text, null)

    fun openTextTask(activity: Activity, task: SiwcTextTask): Boolean =
        launch(activity, Page.TEXT_TASK, enabled = true, text = null, task = task)

    fun modelPickerIntent(use: SiwcUse, nonce: String): Intent =
        intent(Page.MODEL, false).putExtra(EXTRA_MODEL_USE, use.name).putExtra(EXTRA_PICKER_NONCE, nonce)

    private fun intent(page: Page, enabled: Boolean): Intent = Intent().apply {
        component = ComponentName(PackageNames.MODULE, ALIAS)
        action = PackageNames.MODULE + ".CHATGPT." + page.name
        putExtra(EXTRA_ENABLED, enabled)
    }

    @Suppress("DEPRECATION")
    private fun launch(activity: Activity, page: Page, enabled: Boolean, text: String?, task: SiwcTextTask?): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        if (page == Page.MANUAL && (!enabled || text == null || !SiwcProtocol.validMessage(text))) {
            showToast(activity, "请选择 4096 字以内、不含隐藏控制符的普通文本消息")
            return false
        }
        val intent = intent(page, enabled).apply {
            if (page == Page.MANUAL) putExtra(EXTRA_MESSAGE, text)
            if (page == Page.TEXT_TASK) putExtra(EXTRA_TASK, checkNotNull(task).name)
        }
        return try {
            activity.startActivityForResult(intent, 0x5643)
            true
        } catch (_: Exception) {
            showToast(activity, "无法打开 WCX1，请确认已安装同版本的独立应用")
            false
        }
    }
}
