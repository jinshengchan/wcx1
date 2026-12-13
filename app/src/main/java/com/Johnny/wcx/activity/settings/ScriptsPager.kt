package com.Johnny.wcx.activity.settings

import android.os.Process
import com.Johnny.wcx.ui.dashboard.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.Johnny.wcx.features.items.scripting_python.PythonScriptingFeature
import h.Hchat.hooks.items.script.ScriptPluginRuntime
import h.Hchat.ui.miuix.ScriptPluginMiuixTabContent
import h.Hchat.ui.miuix.ScriptPluginReadmeTabDialog

/**
 * 「脚本」独立页 —— WCX 专属脚本插件中心。
 *
 * 子页面（在线插件 / 本地插件管理 / 脚本功能诊断）通过设置页导航栈整页跳转，
 * 与 Hchat 的观感一致（不再使用 Dialog 覆盖层）。
 */
@Composable
fun ScriptsPager(
    onOpenCategory: (String) -> Unit,
    onSearch: () -> Unit,
    onOpenMarket: () -> Unit = {},
    onOpenManager: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
    onOpenFaq: () -> Unit = {},
) {
    val context = LocalContext.current
    val activity = LocalComponentActivity.current
    var pythonEnabled by remember { mutableStateOf(PythonScriptingFeature.configuredEnabled) }
    var readmePlugin by remember { mutableStateOf<ScriptPluginRuntime.ScriptPlugin?>(null) }

    DashboardPage("脚本", actions = { DashboardButton(WcxIcons.Search, "搜索功能", onSearch) }) {
        item {
            ScriptPluginMiuixTabContent(
                context = context,
                onOpenManager = onOpenManager,
                onOpenReadme = { plugin -> readmePlugin = plugin },
                onOpenMarket = onOpenMarket,
                onOpenDiagnostics = onOpenDiagnostics,
                onOpenFaq = onOpenFaq,
                runtimeRows = {
                    DashboardRow(
                        "Python 脚本", WcxIcons.CodeXml, Tile.Purple, divider = true, arrow = false,
                        summary = if (Process.is64Bit()) null else "当前进程不支持 Python 运行时",
                        toggle = {
                            DashboardSwitch("Python 脚本", pythonEnabled, enabled = Process.is64Bit()) { checked ->
                                PythonScriptingFeature.applyToggle(checked)
                                pythonEnabled = checked
                            }
                        },
                    ) { PythonScriptingFeature.onClick(activity) }
                    DashboardRow("JavaScript 设置", WcxIcons.Braces, divider = true) { onOpenCategory("脚本 (JS)") }
                    DashboardRow("Java 设置", WcxIcons.FileCode, Tile.Orange, divider = true) { onOpenCategory("脚本 (Java)") }
                },
            )
        }
    }

    val pending = readmePlugin
    if (pending != null) {
        ScriptPluginReadmeTabDialog(
            context = context,
            plugin = pending,
            onClose = { readmePlugin = null },
        )
    }
}
