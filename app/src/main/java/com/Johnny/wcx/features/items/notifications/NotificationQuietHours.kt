package com.Johnny.wcx.features.items.notifications

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.ContactsSelector
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalTime

@Feature(
    name = "消息通知免打扰",
    categories = ["通知"],
    description = "全天或指定时段静默新消息通知，保留例外会话的通知"
)
object NotificationQuietHours : ClickableFeature() {
    @Serializable
    private data class Settings(
        val always: Boolean = false,
        val start: String = "22:00",
        val end: String = "07:00",
        val exceptions: Set<String> = emptySet()
    ) {
        fun activeAt(now: LocalTime): Boolean {
            if (always) return true
            val from = time(start) ?: return false
            val until = time(end) ?: return false
            return if (from <= until) now >= from && now < until else now >= from || now < until
        }

        fun valid() = always || time(start) != null && time(end) != null && time(start) != time(end)
    }

    private var stored by WePrefs.prefOption("quiet_notification_hours", "")

    private fun readSettings(): Settings? =
        if (stored.isEmpty()) Settings() else runCatching { Json.decodeFromString<Settings>(stored) }.getOrNull()

    private fun time(text: String): LocalTime? = runCatching { LocalTime.parse(text) }.getOrNull()

    internal fun suppress(talker: String): Boolean {
        if (!configuredEnabled || talker.isBlank()) return false
        val settings = readSettings() ?: return false
        return talker !in settings.exceptions && settings.activeAt(LocalTime.now())
    }

    override fun onClick(context: ComponentActivity) {
        showComposeDialog(context) {
            var settings by remember { mutableStateOf(readSettings() ?: Settings()) }
            AlertDialogContent(
                title = { Text("消息通知免打扰") },
                text = {
                    DefaultColumn {
                        ListItem(
                            modifier = Modifier.clickable { settings = settings.copy(always = !settings.always) },
                            headlineContent = { Text("全天免打扰") },
                            trailingContent = { Switch(checked = settings.always, onCheckedChange = null) },
                        )
                        if (!settings.always) {
                            OutlinedTextField(
                                value = settings.start,
                                onValueChange = { settings = settings.copy(start = it.take(5)) },
                                label = { Text("开始时间（HH:mm）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = settings.end,
                                onValueChange = { settings = settings.copy(end = it.take(5)) },
                                label = { Text("结束时间（HH:mm，支持跨零点）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        ListItem(
                            modifier = Modifier.clickable {
                                val contacts = WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups()
                                showComposeDialog(context) {
                                    ContactsSelector("选择例外会话", contacts, settings.exceptions, onDismiss) {
                                        settings = settings.copy(exceptions = it)
                                        onDismiss()
                                    }
                                }
                            },
                            headlineContent = { Text("例外会话（${settings.exceptions.size}）") },
                        )
                    }
                },
                confirmButton = {
                    Button(enabled = settings.valid(), onClick = {
                        stored = Json.encodeToString(settings)
                        onDismiss()
                    }) { Text("保存") }
                },
                dismissButton = { TextButton(onDismiss) { Text("取消") } }
            )
        }
    }
}
