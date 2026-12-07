package com.Johnny.wcx.features.items.moments

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.ListItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToast
import com.Johnny.wcx.utils.android.writeDownloadExport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.Writer
import java.time.ZonedDateTime

@Feature(name = "朋友圈导出", categories = ["朋友圈"], description = "导出自己的朋友圈正文和媒体链接为 Markdown 或 JSON")
object MomentsExport : ClickableFeature() {
    override val noSwitchWidget = true

    override fun onClick(context: ComponentActivity) {
        val account = WeApi.selfWxId
        if (account.isBlank()) {
            showToast("请先登录微信")
            return
        }
        showComposeDialog(context) {
            var years by remember { mutableIntStateOf(0) }
            var json by remember { mutableStateOf(false) }
            AlertDialogContent(
                title = { Text("朋友圈导出") },
                text = {
                    DefaultColumn {
                        listOf(0 to "全部", 1 to "近一年", 3 to "近三年").forEach { (value, title) ->
                            ListItem(
                                modifier = Modifier.clickable { years = value },
                                headlineContent = { Text(title) },
                                trailingContent = { RadioButton(selected = years == value, onClick = null) },
                            )
                        }
                        ListItem(
                            modifier = Modifier.clickable { json = !json },
                            headlineContent = { Text(if (json) "JSON" else "Markdown") },
                            trailingContent = { Switch(checked = json, onCheckedChange = null) },
                        )
                        Text("媒体保留链接，文件保存到 Download/WCX。")
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        export(account, years, json)
                        onDismiss()
                    }) { Text("导出") }
                },
                dismissButton = { TextButton(onDismiss) { Text("取消") } },
            )
        }
    }

    private fun export(account: String, years: Int, json: Boolean) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                check(account == WeApi.selfWxId) { "微信账号已切换" }
                val since = if (years == 0) 0L else ZonedDateTime.now().minusYears(years.toLong()).toEpochSecond()
                val rows = BatchDeleteMoments.loadMyMomentsForExport(since)
                check(account == WeApi.selfWxId) { "微信账号已切换" }
                val file = "朋友圈_${System.currentTimeMillis()}." + if (json) "json" else "md"
                writeDownloadExport(file, if (json) "application/json" else "text/markdown") { output ->
                    val writer = output.bufferedWriter(Charsets.UTF_8)
                    if (json) {
                        writer.write("[")
                        rows.forEachIndexed { index, row ->
                            if (index != 0) writer.write(",")
                            writer.write(JSONObject().put("snsId", row.snsId.toULong().toString())
                                .put("createdAt", row.createTime).put("type", row.kind)
                                .put("text", row.preview).put("mediaUrls", JSONArray(row.images)).toString())
                        }
                        writer.write("]")
                    } else {
                        writer.write("# 朋友圈导出\n")
                        rows.forEach { writeMarkdown(writer, it) }
                    }
                    writer.flush()
                    check(account == WeApi.selfWxId) { "微信账号已切换" }
                }
                showToast("已导出 ${rows.size} 条朋友圈到 Download/WCX/$file")
            } catch (error: Exception) {
                WeLogger.w("MomentsExport", "Moments export failed", error)
                showToast("朋友圈导出失败")
            }
        }
    }

    private fun writeMarkdown(writer: Writer, row: BatchDeleteMoments.MomentItem) {
        writer.write("\n## ${row.createTimeText}\n\n")
        if (row.preview.isNotBlank()) row.preview.lineSequence().forEach { writer.write("    $it\n") }
        row.images.forEachIndexed { index, url ->
            val parsed = Uri.parse(url)
            if (parsed.scheme in listOf("https", "http") && !parsed.host.isNullOrBlank()) {
                val escaped = url.replace("(", "%28").replace(")", "%29").replace(Regex("\\s"), "%20")
                writer.write("\n[媒体 ${index + 1}]($escaped)\n")
            }
        }
    }
}
