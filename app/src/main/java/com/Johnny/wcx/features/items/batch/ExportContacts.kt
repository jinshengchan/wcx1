package com.Johnny.wcx.features.items.batch

import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.android.showToastSuspend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

@Feature(
    name = "导出通讯录",
    categories = ["批量操作"],
    description = "将当前微信账号的好友和群聊导出为 CSV，保存到 Download/WCX 目录"
)
object ExportContacts : ClickableFeature() {
    override val noSwitchWidget = true

    override fun onClick(context: ComponentActivity) {
        val database = runCatching { WeDatabaseApi.db }.getOrNull()
        showComposeDialog(context) {
            AlertDialogContent(
                title = { Text("导出通讯录") },
                text = { Text(if (database != null) "将好友和群聊导出为本地 CSV 文件。" else "请先进入微信，等待通讯录加载完成。") },
                confirmButton = {
                    Button(enabled = database != null, onClick = {
                        onDismiss()
                        CoroutineScope(Dispatchers.IO).launch {
                            runCatching {
                                check(WeDatabaseApi.db === database) { "微信账号已切换" }
                                val friends = WeDatabaseApi.getFriends()
                                val groups = WeDatabaseApi.getGroups()
                                check(WeDatabaseApi.db === database) { "微信账号已切换" }
                                val directory = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "WCX")
                                check(directory.isDirectory || directory.mkdirs()) { "无法创建下载目录" }
                                val file = File(directory, "wcx_contacts_${System.currentTimeMillis()}.csv")
                                val staging = File.createTempFile("wcx_contacts_", ".tmp", directory)
                                try {
                                    staging.bufferedWriter(Charsets.UTF_8).use { writer ->
                                        writer.write("\uFEFF类型,微信ID,昵称,备注,微信号\r\n")
                                        for (friend in friends) {
                                            writer.write(csvRow("好友", friend.wxId, friend.nickname, friend.remarkName, friend.customWxId))
                                        }
                                        for (group in groups) {
                                            writer.write(csvRow("群聊", group.wxId, group.nickname, "", ""))
                                        }
                                    }
                                    check(WeDatabaseApi.db === database) { "微信账号已切换" }
                                    check(staging.renameTo(file)) { "无法保存导出文件" }
                                } finally {
                                    staging.delete()
                                }
                                file.absolutePath
                            }.onSuccess { showToastSuspend("通讯录已导出到 $it") }
                                .onFailure { showToastSuspend("通讯录导出失败：${it.message}") }
                        }
                    }) { Text("导出") }
                },
                dismissButton = { TextButton(onDismiss) { Text("取消") } }
            )
        }
    }

    private fun csvRow(vararg fields: String): String = fields.joinToString(",", postfix = "\r\n") { field ->
        val escaped = field.replace("\"", "\"\"")
        val first = field.trimStart().firstOrNull()
        val safe = if (first != null && first in "=+-@") "'$escaped" else escaped
        "\"$safe\""
    }
}
