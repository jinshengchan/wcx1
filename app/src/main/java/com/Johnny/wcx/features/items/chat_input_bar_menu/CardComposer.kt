package com.Johnny.wcx.features.items.chat_input_bar_menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.net.URI

internal data class WebCardDraft(
    val title: String,
    val description: String,
    val cover: String,
    val link: String,
) {
    // A blank destination intentionally links to the image, as in v349.
    val destination: String get() = link.ifBlank { cover }

    fun validationError(): String? = when {
        title.isBlank() -> "请填写标题"
        description.isBlank() -> "请填写描述"
        cover.isNotBlank() && !validUrl(cover) -> "封面请使用 HTTPS 图片直链"
        !validUrl(destination) -> "请填写 HTTPS 跳转网址，或提供封面直链"
        else -> null
    }

    private fun validUrl(value: String): Boolean {
        if (value.length !in 1..2048 || value.any { it.isWhitespace() || it.isISOControl() }) return false
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() &&
            uri.rawUserInfo == null && uri.port in setOf(-1, 443)
    }
}

/** Both menu entries share this editor. Preview is offline; only the final confirmation can submit. */
@Composable
internal fun CardComposer(
    recipient: String,
    initialLink: String,
    xml: String?,
    dismiss: () -> Unit,
    submit: suspend (WebCardDraft?) -> String?,
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var cover by remember { mutableStateOf("") }
    var link by remember { mutableStateOf(initialLink) }
    var preview by remember { mutableStateOf<WebCardDraft?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val ready = preview != null || xml != null

    AlertDialogContent(
        title = { Text(if (ready) "确认卡片" else "网页卡片") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("发送至：$recipient", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                val card = preview
                if (xml != null) {
                    Text("将按原格式提交输入框里的 XML，请先核对内容。")
                    Text(xml.take(2048) + if (xml.length > 2048) "…（仅预览前 2048 字符）" else "",
                        style = MaterialTheme.typography.bodySmall)
                } else if (card == null) {
                    OutlinedTextField(value = title, onValueChange = { title = it.take(128); error = null },
                        label = { Text("标题") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = description, onValueChange = { description = it.take(512); error = null },
                        label = { Text("描述") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = link, onValueChange = { link = it; error = null },
                        label = { Text("跳转网址") }, placeholder = { Text("https://…") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = cover, onValueChange = { cover = it; error = null },
                        label = { Text("封面直链（可选）") }, placeholder = { Text("https://…/cover.jpg") },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("跳转网址留空时打开封面。预览不联网。", style = MaterialTheme.typography.bodySmall)
                } else {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(card.title, style = MaterialTheme.typography.titleMedium)
                            Text(card.description, style = MaterialTheme.typography.bodyMedium)
                            Text(card.destination, color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (card.cover.isNotBlank()) {
                        Text("确认发送后才会下载并提交封面（限 2 MB）：\n${card.cover}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (preview != null && !busy) {
                    preview = null
                    error = null
                } else dismiss()
            }) { Text(if (preview != null && !busy) "返回编辑" else "取消") }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                if (!ready) {
                    val draft = WebCardDraft(title.trim(), description.trim(), cover.trim(), link.trim())
                    error = draft.validationError()
                    if (error == null) preview = draft
                } else if (!busy) {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            error = submit(preview)
                            if (error == null) dismiss()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            error = "提交失败，请检查封面直链和当前会话。"
                        } finally {
                            busy = false
                        }
                    }
                }
            }) {
                Text(when { busy -> "提交中…"; ready -> "确认发送"; else -> "预览" })
            }
        }
    )
}
