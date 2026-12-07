package com.Johnny.wcx.features.items.notifications

import android.content.ContentValues
import android.os.SystemClock
import android.speech.tts.TextToSpeech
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
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.WeDatabaseListenerApi
import com.Johnny.wcx.features.api.core.models.MessageType
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.preferences.WePrefs.Companion.prefOption
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.HostInfo
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.runOnUiThread
import com.Johnny.wcx.utils.strings.isGroupChatWxId

@Feature(name = "消息语音播报", categories = ["通知"], description = "使用系统语音引擎朗读收到的新文本消息")
object TtsAnnounce : ClickableFeature(), WeDatabaseListenerApi.IInsertListener {
    private const val TAG = "TtsAnnounce"
    private var announceGroup by prefOption("tts_announce_group", false)
    private var minInterval by prefOption("tts_announce_min_interval", 3)
    private var maxLength by prefOption("tts_announce_max_length", 60)

    private var engine: TextToSpeech? = null
    private var generation = 0
    private var ready = false
    private var nextAnnouncement: Announcement? = null
    private var lastSpoken: Long? = null

    private data class Announcement(val account: String, val talker: String, val text: String, val receivedAt: Long)

    override fun onEnable() {
        WeDatabaseListenerApi.addListener(this)
    }

    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        runOnUiThread {
            generation++
            runCatching { engine?.shutdown() }
            engine = null
            ready = false
            nextAnnouncement = null
            lastSpoken = null
        }
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (table != "message" || !configuredEnabled || values.getAsInteger("type") != MessageType.TEXT.code ||
            values.getAsInteger("isSend") != 0
        ) return
        val talker = values.getAsString("talker")?.takeIf { it.isNotBlank() } ?: return
        val group = talker.isGroupChatWxId
        if (group && !announceGroup || NotificationQuietHours.suppress(talker)) return
        val time = values.getAsLong("createTime") ?: return
        val millis = if (time in 1L until 10_000_000_000L) time * 1_000L else time
        if (System.currentTimeMillis() - millis !in -5_000L..60_000L) return
        val raw = values.getAsString("content") ?: return
        val text = (if (group) raw.substringAfter(":\n") else raw).trim().take(maxLength.coerceIn(10, 200))
        if (text.isEmpty()) return
        val account = WeApi.selfWxId.takeIf { it.isNotBlank() } ?: return
        val speaker = if (group) raw.substringBefore(":\n", "") else talker
        val name = speaker.takeIf { it.isNotBlank() }?.let {
            runCatching { WeDatabaseApi.getDisplayName(it) }.getOrNull()
        }?.takeIf { it.isNotBlank() && it != speaker } ?: if (group) "群消息" else "新消息"
        val announcement = Announcement(account, talker, "$name：$text", SystemClock.elapsedRealtime())
        runOnUiThread { enqueue(announcement) }
    }

    private fun allowed(announcement: Announcement): Boolean =
        isActive && configuredEnabled && announcement.account == WeApi.selfWxId &&
            SystemClock.elapsedRealtime() - announcement.receivedAt < 15_000L &&
            (!announcement.talker.isGroupChatWxId || announceGroup) && !NotificationQuietHours.suppress(announcement.talker)

    private fun enqueue(announcement: Announcement) {
        if (!allowed(announcement)) return
        if (ready) {
            speak(announcement)
            return
        }
        nextAnnouncement = announcement
        if (engine != null) return
        val init = ++generation
        engine = runCatching {
            TextToSpeech(HostInfo.application) { status ->
                runOnUiThread {
                    if (generation != init || !isActive) return@runOnUiThread
                    if (status != TextToSpeech.SUCCESS) {
                        runCatching { engine?.shutdown() }
                        engine = null
                        nextAnnouncement = null
                        return@runOnUiThread
                    }
                    ready = true
                    val pending = nextAnnouncement
                    nextAnnouncement = null
                    if (pending != null) speak(pending)
                }
            }
        }.onFailure { WeLogger.w(TAG, "System text-to-speech unavailable", it) }.getOrNull()
    }

    private fun speak(announcement: Announcement) {
        if (!allowed(announcement)) return
        val now = SystemClock.elapsedRealtime()
        if (lastSpoken?.let { now - it < minInterval.coerceIn(0, 60) * 1_000L } == true) return
        if (engine?.speak(announcement.text, TextToSpeech.QUEUE_FLUSH, null, "wcx-tts-$now") == TextToSpeech.SUCCESS) {
            lastSpoken = now
        }
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var groups by remember { mutableStateOf(announceGroup) }
            var interval by remember { mutableStateOf(minInterval.toString()) }
            var length by remember { mutableStateOf(maxLength.toString()) }
            val seconds = interval.toIntOrNull()?.takeIf { it in 0..60 }
            val chars = length.toIntOrNull()?.takeIf { it in 10..200 }
            AlertDialogContent(
                title = { Text("消息语音播报") },
                text = {
                    DefaultColumn {
                        ListItem(
                            modifier = Modifier.clickable { groups = !groups },
                            headlineContent = { Text("播报群聊消息") },
                            trailingContent = { Switch(checked = groups, onCheckedChange = null) },
                        )
                        OutlinedTextField(interval, { interval = it.take(2) }, singleLine = true,
                            label = { Text("最短间隔（0–60 秒）") })
                        OutlinedTextField(length, { length = it.take(3) }, singleLine = true,
                            label = { Text("最多朗读字数（10–200）") })
                    }
                },
                confirmButton = {
                    Button(enabled = seconds != null && chars != null, onClick = {
                        minInterval = seconds ?: return@Button
                        maxLength = chars ?: return@Button
                        announceGroup = groups
                        onDismiss()
                    }) { Text("保存") }
                },
                dismissButton = { TextButton(onDismiss) { Text("取消") } }
            )
        }
    }
}
