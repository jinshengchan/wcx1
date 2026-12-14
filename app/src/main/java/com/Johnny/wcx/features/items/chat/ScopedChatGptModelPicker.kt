package com.Johnny.wcx.features.items.chat

import android.app.Activity
import android.content.Intent
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.siwc.SiwcEntry
import com.Johnny.wcx.siwc.SiwcProtocol
import com.Johnny.wcx.siwc.SiwcUse
import com.Johnny.wcx.utils.android.showToast
import java.security.MessageDigest
import java.util.UUID

/** UI-only last-saved label. Never a binding, entitlement status, or credential. */
internal object ChatGptModelLabels {
    private fun key(account: String, use: SiwcUse): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(account.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        return "ai_chatgpt_last_saved_label_v1_${use.name}_$hash"
    }

    fun read(account: String?, use: SiwcUse): String? = if (account == null || AiConfig.account() != account) null else
        WePrefs.getStringOrDef(key(account, use), "").takeIf(SiwcProtocol::validModelId)
            .takeIf { AiConfig.account() == account }

    fun accept(account: String, use: SiwcUse, nonce: String, result: Intent?): Boolean {
        if (AiConfig.account() != account || result == null) return false
        val saved = runCatching {
            if (result.getStringExtra(SiwcEntry.EXTRA_PICKER_NONCE) != nonce ||
                result.getStringExtra(SiwcEntry.EXTRA_MODEL_USE) != use.name) return@runCatching null
            result.getStringExtra(SiwcEntry.EXTRA_SAVED_MODEL)?.takeIf(SiwcProtocol::validModelId)
        }.getOrNull() ?: return false
        if (AiConfig.account() != account) return false
        WePrefs.putString(key(account, use), saved)
        return AiConfig.account() == account
    }
}

private class PendingModelUse(val use: SiwcUse, val nonce: String, val startedAt: Long)

@Composable
internal fun rememberScopedModelPicker(activity: ComponentActivity, account: String?, onSaved: () -> Unit): (SiwcUse) -> Unit {
    val latestSaved by rememberUpdatedState(onSaved)
    var launcher by remember(activity, account) { mutableStateOf<ActivityResultLauncher<Intent>?>(null) }
    var pending by remember(activity, account) { mutableStateOf<PendingModelUse?>(null) }
    DisposableEffect(activity, account) {
        val registration = runCatching {
            activity.activityResultRegistry.register(
                "wcx.model.choice." + UUID.randomUUID(), ActivityResultContracts.StartActivityForResult(),
            ) { result ->
                val req = pending
                pending = null
                if (req != null && account != null && result.resultCode == Activity.RESULT_OK &&
                    SystemClock.elapsedRealtime() - req.startedAt in 0..900_000 &&
                    ChatGptModelLabels.accept(account, req.use, req.nonce, result.data)
                ) latestSaved()
            }
        }.getOrNull()
        launcher = registration
        onDispose {
            pending = null
            registration?.unregister()
            launcher = null
        }
    }
    return { use ->
        val current = launcher
        if (current == null || account.isNullOrBlank() || AiConfig.account() != account ||
            activity.isFinishing || activity.isDestroyed
        ) {
            showToast(activity, "请在当前微信账号就绪后重新打开模型管理")
        } else if (pending == null) {
            val nonce = UUID.randomUUID().toString()
            pending = PendingModelUse(use, nonce, SystemClock.elapsedRealtime())
            try {
                current.launch(SiwcEntry.modelPickerIntent(use, nonce))
            } catch (_: Exception) {
                pending = null
                showToast(activity, "无法打开 WCX1，请确认已安装同版本的独立应用")
            }
        }
    }
}
