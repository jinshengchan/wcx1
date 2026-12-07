package com.Johnny.wcx.features.items.chat

import android.content.ContentValues
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseListenerApi
import com.Johnny.wcx.features.api.core.WeMessageApi
import com.Johnny.wcx.features.api.core.models.MessageInfo
import com.Johnny.wcx.features.api.core.models.MessageType
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.preferences.WePrefs.Companion.prefOption
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.collections.LruCache
import com.Johnny.wcx.utils.strings.isGroupChatWxId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

@Feature(name = "拍一拍自动回复", categories = ["聊天"], description = "被拍一拍时发送自定义回复，同一会话冷却 20 秒")
object PatAutoReply : ClickableFeature(), WeDatabaseListenerApi.IInsertListener {
    private const val TAG = "PatAutoReply"
    private var replyText by prefOption("pat_reply_text", "")
    private var privateOnly by prefOption("pat_reply_private_only", true)
    private val cooldowns = LruCache<Pair<String, String>, Long>(maxLimit = 128)
    private val processed = LruCache<Triple<String, String, Long>, Unit>(maxLimit = 256)
    @Volatile private var scope: CoroutineScope? = null

    override fun onEnable() {
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        WeDatabaseListenerApi.addListener(this)
    }

    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        val current = scope
        scope = null
        current?.cancel()
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (table != "message" || !configuredEnabled || values.getAsInteger("type") != MessageType.PAT.code) return
        val sendingScope = scope ?: return
        val text = replyText.trim().takeIf { it.isNotBlank() } ?: return
        val talker = values.getAsString("talker")?.takeIf { it.isNotBlank() } ?: return
        val group = talker.isGroupChatWxId
        if (group && privateOnly) return
        val account = WeApi.selfWxId.takeIf { it.isNotBlank() } ?: return
        val content = values.getAsString("content") ?: return
        val eventId = runCatching {
            val pat = MessageInfo.PatMessage(content)
            if (pat.pattedUser != account || pat.fromUser == account || pat.fromUser.isBlank()) return
            if (group && pat.talker != talker || !group && pat.fromUser != talker) return
            val time = pat.createTime
            val millis = if (time in 1L until 10_000_000_000L) time * 1000 else time
            if (System.currentTimeMillis() - millis !in -5_000L..60_000L) return
            pat.svrId
        }.getOrNull()?.takeIf { it > 0 } ?: return
        val now = SystemClock.elapsedRealtime()
        synchronized(cooldowns) {
            val conversation = account to talker
            val event = Triple(account, talker, eventId)
            if (processed.put(event, Unit) != null || cooldowns[conversation]?.let { now - it < 20_000L } == true) return
            cooldowns[conversation] = now
        }
        sendingScope.launch {
            if (scope !== sendingScope || !configuredEnabled || account != WeApi.selfWxId ||
                text != replyText.trim() || group && privateOnly
            ) return@launch
            runCatching { WeMessageApi.sendText(talker, text) }
                .onFailure { WeLogger.w(TAG, "Pat reply failed", it) }
        }
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var content by remember { mutableStateOf(replyText) }
            var onlyPrivate by remember { mutableStateOf(privateOnly) }
            AlertDialogContent(
                title = { Text("拍一拍自动回复") },
                text = {
                    DefaultColumn {
                        OutlinedTextField(content, { content = it.take(500) }, label = { Text("回复内容") })
                        ListItem(
                            modifier = Modifier.clickable { onlyPrivate = !onlyPrivate },
                            headlineContent = { Text("仅在私聊回复") },
                            trailingContent = { Switch(checked = onlyPrivate, onCheckedChange = null) },
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        replyText = content.trim()
                        privateOnly = onlyPrivate
                        onDismiss()
                    }) { Text("保存") }
                },
                dismissButton = { TextButton(onDismiss) { Text("取消") } }
            )
        }
    }
}
