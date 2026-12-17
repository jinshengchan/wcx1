package com.Johnny.wcx.activity.settings

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.Johnny.wcx.ui.dashboard.LocalDashboardCustomColors
import com.Johnny.wcx.ui.utils.theme.ThemeSettings
import com.Johnny.wcx.constants.Preferences
import com.Johnny.wcx.features.api.core.WeConversationApi
import com.Johnny.wcx.features.core.FeaturesProvider
import com.Johnny.wcx.features.hchat.HchatScriptBootstrap
import com.Johnny.wcx.features.items.secret_friend.HideConversations
import com.Johnny.wcx.features.items.secret_friend.SecretFriendDiagnostics
import com.Johnny.wcx.features.items.secret_friend.SecretFriendState
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.android.showToast
import com.Johnny.wcx.utils.crash.ExitReasonRecorder
import com.Johnny.wcx.utils.MainThreadWatchdog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.crash.ProcessTimeline
import com.Johnny.wcx.BuildConfig
import com.Johnny.wcx.utils.reflection.ClassLoaders
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.core.DexInstallScheduler
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.items.script.ScriptPluginRuntime
import h.Hchat.hooks.items.script.ScriptPluginSettings
import h.Hchat.hooks.items.script.market.PluginMarketSettings
import h.Hchat.preferences.HchatStorage
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 进入即检测；批量修复需要二次确认。 */
@Composable
fun ModuleHealthScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<HealthItem>?>(null) }
    var wechatVersion by remember { mutableStateOf("未识别") }
    var lastScan by remember { mutableStateOf("尚未检测") }
    var scanDurationMs by remember { mutableStateOf(0L) }
    var progress by remember { mutableStateOf<HealthProgress?>(null) }
    var showScanDialog by remember { mutableStateOf(false) }

    suspend fun collect(title: String, steps: List<HealthStep>): List<HealthItem> {
        val collected = mutableListOf<HealthItem>()
        SelfCheckLog.start(title, steps.size)
        steps.forEachIndexed { index, step ->
            progress = HealthProgress(title, step.title, index.toFloat() / steps.size)
            // Let the actual first step reach the dialog even if every read finishes in one frame.
            if (showScanDialog && index == 0) androidx.compose.runtime.withFrameNanos { }
            val outcome = withContext(Dispatchers.IO) {
                runCatching { step.run() }.getOrElse { error ->
                    listOf(HealthItem(step.title, step.title, "异常", false, "执行「${step.title}」时抛出异常：\n$error"))
                }
            }
            collected += outcome
            outcome.forEach { item -> SelfCheckLog.step(item.ok, item.label, item.value) }
        }
        SelfCheckLog.end(title, collected.count { it.ok }, collected.size)
        return collected
    }

    // Claim the run synchronously. A second tap cannot start an overlapping repair or scan.
    fun scan(repair: Boolean = false, item: HealthItem? = null, manual: Boolean = false) {
        if (progress != null) return
        showScanDialog = manual
        progress = HealthProgress("正在检测", "准备中…")
        scope.launch {
            try {
                item?.action?.let { action ->
                    progress = HealthProgress("正在处理", item.label)
                    val message = withContext(Dispatchers.IO) {
                        runCatching { action() }.getOrElse { "执行失败：" + (it.message ?: it.javaClass.simpleName) }
                    }
                    showToast(message)
                }
                val repairLog = if (repair) collect("一键修复", moduleRepairSteps(context)) else null
                val startedAt = android.os.SystemClock.elapsedRealtime()
                val snapshot = collect(if (manual) "正在检测" else "模块自检", moduleHealthSteps(context))
                // current() reads package and patch metadata. Refresh even if the new rows compare equal.
                val version = withContext(Dispatchers.IO) {
                    runCatching { WeChatApis.version()?.current()?.displayVersion() }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: "未识别"
                }
                val elapsed = android.os.SystemClock.elapsedRealtime() - startedAt
                if (manual) {
                    progress = HealthProgress("正在检测", "检测完成", 1f)
                    // Start the minimum visible interval after the completion frame, not during a cold render.
                    androidx.compose.runtime.withFrameNanos { }
                    delay((550L - elapsed).coerceAtLeast(160L))
                }
                items = snapshot
                wechatVersion = version
                scanDurationMs = elapsed
                lastScan = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                if (repairLog != null) showReportDialog(context, "一键修复结果", repairLog, snapshot)
            } finally {
                showScanDialog = false
                progress = null
            }
        }
    }

    LaunchedEffect(Unit) { scan() }
    CompositionLocalProvider(LocalDashboardCustomColors provides ThemeSettings.customColor) {
        ModuleHealthDashboard(
            results = items,
            progress = progress,
            moduleVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            wechatVersion = wechatVersion,
            lastScan = lastScan,
            durationMs = scanDurationMs,
            onBack = onBack,
            onRescan = { scan(manual = true) },
            onRepair = { scan(repair = true) },
            onAction = { scan(item = it) },
            onCopy = { title, body -> copyHealthText(context, title, body) },
            showScanDialog = showScanDialog,
        )
    }
}

private fun copyHealthText(context: Context, title: String, body: String) {
    val copied = runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(title, body))
    }.isSuccess
    showToast(if (copied) "已复制" else "复制失败")
}

private class HealthStep(val title: String, val run: () -> List<HealthItem>)

/** 报告上限：避免出现「一万字」粘贴不完的情况。 */
private const val MAX_REPORT_CHARS = 3000

private fun showReportDialog(context: Context, title: String, items: List<HealthItem>, snapshot: List<HealthItem>) {
    val failures = snapshot.filter { it.status == HealthStatus.Fail }
    val body = buildString {
        val before = items.firstOrNull { it.section == "修复前体检" }
        if (before != null) appendLine("修复前：${before.detail}")
        when {
            snapshot.isEmpty() -> appendLine("未取得复检结果，请重新检测。")
            else -> appendLine("复检：共 ${snapshot.size} 项检测，异常 ${failures.size} 项")
        }
        failures.forEach { appendLine("· ${it.label}：${it.value}") }
        val stepIssues = items.filter { !it.ok && it.section !in listOf("修复后复检", "前后对比") }
        if (stepIssues.isNotEmpty()) {
            appendLine("\n未完成的修复步骤")
            stepIssues.forEach { appendLine("· ${it.label}：${it.value}") }
        }
    }.let { if (it.length <= MAX_REPORT_CHARS) it else it.take(MAX_REPORT_CHARS) + "\n…请在完整报告中查看" }
    runCatching {
        AlertDialog.Builder(context)
            .setTitle(title)
            .setMessage(body)
            .setNeutralButton("复制") { _, _ -> copyHealthText(context, title, body) }
            .setPositiveButton("知道了", null)
            .show()
    }
}

// ---------------------------------------------------------------------------
//  自检步骤（全量）
// ---------------------------------------------------------------------------

private fun moduleHealthSteps(context: Context): List<HealthStep> = listOf(
    HealthStep("功能清单与分类启用概况") { featureOverview() },
    HealthStep("最近错误") { recentProblemSection() },
    HealthStep("微信公共 API 层") { wechatApiLayer(context) },
    HealthStep("脚本运行时") { scriptRuntime(context) },
    HealthStep("Hook 安装任务与就绪阶段") { hookTasks() },
    HealthStep("关键类锚点") { anchors() },
    HealthStep("密友功能") { secretFriendSection() },
    HealthStep("退出原因与主线程卡顿") { lastExitItems(context) },
)

/** 只汇总当前进程能读取的日志；历史报错是排查线索，不等于此刻功能失效。 */
private fun recentProblemSection(): List<HealthItem> {
    val section = "最近错误"
    val digest = runCatching { WeLogger.digest(12) }.getOrElse {
        return listOf(HealthItem("运行日志", section, "读取失败", false, "当前进程的运行日志无法读取。"))
    }
    if (digest.fileName == null) {
        return listOf(HealthItem("运行日志", section, "暂无记录", true,
            "当前进程尚无日志；这里无法判断微信进程里的功能是否生效。"))
    }
    val detail = buildString {
        append("来源：").append(digest.fileName)
        append("（当前进程日志尾部，最多读取 256 KiB）\n")
        append("历史错误仅供定位，不能证明该功能此刻仍然失效。微信进程问题请查看其运行日志。\n\n")
        digest.problems.forEach { problem ->
            append("· ").append(problem.header).append('\n')
            problem.detail.take(4).forEach { append("  ").append(it).append('\n') }
        }
    }
    return listOf(HealthItem(
        "运行日志", section,
        "尾部错误 ${digest.errorCount}，警告 ${digest.warnCount}",
        true, // 历史日志不是当前故障，不计入自检失败项。
        detail,
    ))
}

/**
 * 「上次进程退出原因」——用来区分是系统内存回收、崩溃、ANR 还是用户强行停止。
 * 这段信息是判断「模块有没有主动杀微信」的直接依据。
 */
private fun lastExitItems(context: Context): List<HealthItem> {
    val out = mutableListOf<HealthItem>()

    val summary = runCatching { ExitReasonRecorder.summary(context) }.getOrNull()
    val diagnosis = runCatching { ExitReasonRecorder.diagnosis(context) }.getOrNull()
    out += HealthItem(
        "上次进程退出",
        "运行状态",
        summary ?: "无记录（需 Android 11 及以上）",
        true,
        diagnosis ?: ("Android 11 起系统会记录进程退出原因（内存不足回收 / Java 或原生崩溃 / ANR / 强行停止）。\n" +
            "当前还没有可用记录：可能是首次安装、系统版本过低，或系统未保留记录。"),
    )

    val starts = runCatching { ProcessTimeline.todayStartCount(context) }.getOrDefault(0)
    val pss = runCatching { ProcessTimeline.currentPssMb(context) }.getOrDefault(0)
    out += HealthItem(
        "主进程启动次数",
        "运行状态",
        if (starts > 0) "今日 " + starts + " 次" else "无记录",
        true,
        "每次微信进程启动会记 1 次。\n" +
            "若明显多于你手动打开微信的次数，说明进程在后台被反复杀掉或被系统反复拉起。\n" +
            "当前进程内存（PSS）：" + (if (pss > 0) pss.toString() + "MB" else "未知"),
    )

    val recent = runCatching { ProcessTimeline.recent(context, 5) }.getOrDefault(emptyList())
    if (recent.isNotEmpty()) {
        out += HealthItem(
            "最近启动记录",
            "运行状态",
            recent.first(),
            true,
            recent.joinToString("\n"),
        )
    }

    // 主线程卡顿：ANR 的直接来源，记录卡住时主线程在跑谁。
    val janks = runCatching { MainThreadWatchdog.recent(context) }.getOrDefault(emptyList())
    if (janks.isNotEmpty()) {
        out += HealthItem(
            "主线程卡顿",
            "运行状态",
            janks.first(),
            true,
            "主线程单条消息超过 2 秒即记录（ANR 阈值为 5 秒）：\n" + janks.joinToString("\n"),
        )
    }
    return out
}

/** 「一键修复」动作（重建引导链路），供多处复用。 */
private fun repairAction(context: Context): Pair<String, () -> String> =
    "一键修复" to {
        runCatching { HchatScriptBootstrap.reinitializeFully().joinToString("；") }
            .getOrElse { "异常：" + (it.message ?: it.javaClass.simpleName) }
    }

private fun openScriptSwitchAction(context: Context): Pair<String, () -> String> =
    "开启总开关" to {
        runCatching { ScriptPluginRuntime.setGlobalEnabled(context, true) }
            .fold({ "插件总开关已开启" }, { "开启失败：" + (it.message ?: "未知原因") })
    }

private fun featureOverview(): List<HealthItem> {
    val items = FeaturesProvider.ALL_HOOK_ITEMS
    val out = mutableListOf<HealthItem>()
    out += HealthItem(
        "功能总数", "功能清单与分类启用概况", "${items.size} 个", true,
        "模块共注册 ${items.size} 个功能项（含各类开关与可点击功能）。",
    )
    items.groupBy { it.categories.firstOrNull() ?: "未分类" }
        .toSortedMap()
        .forEach { (category, list) ->
            val on = list.count { WePrefs.getBoolOrFalse(it.name) }
            val detail = buildString {
                append("该分类共 ${list.size} 个功能，当前已启用 $on 个。\n\n")
                list.forEach { item ->
                    val enabled = WePrefs.getBoolOrFalse(item.name)
                    append(if (enabled) "✅ " else "⬜ ")
                        .append(item.name)
                        .append(if (enabled) "" else "（未启用）")
                        .append("\n")
                }
                if (on == 0) append("\n该分类目前没有任何功能被启用——若你期望其中某功能生效，请到「功能」页对应分类手动开启。")
            }
            out += HealthItem("分类·$category", "功能清单与分类启用概况", "${list.size} 个，已启用 $on", true, detail)
        }
    return out
}

// An unreadable probe is neither a successful check nor evidence that a repair would help.
private fun unreadable(label: String, section: String) = HealthItem(
    label, section, "未取得检测结果", false,
    "本次无法读取「$label」的状态，不能据此判断功能是否正常。请在微信内打开模块并稍后重新检测。",
)

private fun wechatApiLayer(context: Context): List<HealthItem> {
    val section = "微信公共 API 层"
    val out = mutableListOf<HealthItem>()
    val repair = repairAction(context)
    out += apiItem(section, "微信 API·数据库", runCatching { WeChatApis.database() }.getOrNull(), repair)
    out += apiItem(section, "微信 API·账号", runCatching { WeChatApis.account() }.getOrNull(), repair)
    out += apiItem(section, "微信 API·联系人", runCatching { WeChatApis.contacts() }.getOrNull(), repair)
    out += apiItem(section, "微信 API·会话", runCatching { WeChatApis.conversations() }.getOrNull(), repair)
    out += apiItem(section, "微信 API·消息", runCatching { WeChatApis.messages() }.getOrNull(), repair)
    out += apiItem(section, "微信 API·群聊", runCatching { WeChatApis.chatrooms() }.getOrNull(), repair)
    out += apiItem(section, "微信 API·版本", runCatching { WeChatApis.version() }.getOrNull(), repair)

    val diagnostics = runCatching { WeChatApis.diagnostics() }.getOrNull()
    val issues = runCatching { diagnostics?.buildCompatibilityIssues() }.getOrNull()
    if (issues == null) {
        out += unreadable("微信 API·完整性自检", section)
        return out
    }
    val report = runCatching { diagnostics?.buildReport() }.getOrNull() ?: "未取得详细报告"
    out += HealthItem(
        "微信 API·完整性自检", section,
        if (issues.isBlank()) "全部能力就绪" else "存在缺失项",
        issues.isBlank(),
        if (issues.isBlank()) {
            "微信公共 API 全部关键能力均可用。\n\n完整报告：\n$report"
        } else {
            "以下关键能力缺失，对应的用户功能可能失效：\n$issues\n\n完整报告：\n$report"
        },
        actionLabel = if (issues.isBlank()) null else repair.first,
        action = if (issues.isBlank()) null else repair.second,
    )
    return out
}

private fun apiItem(section: String, label: String, obj: Any?, repair: Pair<String, () -> String>?): HealthItem =
    if (obj != null) {
        HealthItem(label, section, "已解析", true, "已成功取得该 API 对象：${obj.javaClass.name}。")
    } else {
        HealthItem(
            label, section, "未解析", false,
            "未取得该 API 对象。\n通常是 DexKit 预热未完成，或当前微信版本未适配。\n点「${repair?.first ?: "一键修复"}」重建引导链路后可重试。",
            actionLabel = repair?.first,
            action = repair?.second,
        )
    }

private fun scriptRuntime(context: Context): List<HealthItem> {
    val section = "脚本运行时"
    val out = mutableListOf<HealthItem>()
    val repair = repairAction(context)
    val openSwitch = openScriptSwitchAction(context)

    // A successful null means ready; a thrown probe does not.
    val readiness = runCatching { ScriptPluginRuntime.scriptApiReadinessDetail() }
    val readinessDetail = readiness.getOrNull()
    val ready = readiness.isSuccess && readinessDetail == null
    out += if (readiness.isFailure) unreadable("脚本运行时就绪", section) else HealthItem(
        "脚本运行时就绪", section,
        if (ready) "已就绪" else "未就绪", ready,
        if (ready) "脚本运行时依赖的微信数据库（rcontact/chatroom）可读，插件可正常加载。"
        else "未就绪原因：$readinessDetail\n这会导致「插件总开关」打不开、插件全部加载失败。",
        actionLabel = if (ready) null else repair.first,
        action = if (ready) null else repair.second,
    )

    val bootstrap = runCatching { HchatScriptBootstrap.status }.getOrNull()
    val bootstrapOk = bootstrap != null && (bootstrap.contains("成功") || bootstrap.contains("已安装"))
    out += if (bootstrap == null) unreadable("脚本引导链路", section) else HealthItem(
        "脚本引导链路", section, if (bootstrapOk) "已就绪" else "未就绪", bootstrapOk,
        "引导链路状态：$bootstrap",
        actionLabel = if (bootstrapOk) null else repair.first,
        action = if (bootstrapOk) null else repair.second,
    )

    val globalOn = runCatching {
        HchatStorage.preferences(context, ScriptPluginSettings.PREFS_NAME)
            .getBoolean(ScriptPluginSettings.KEY_ENABLE, ScriptPluginSettings.DEFAULT_ENABLE)
    }.getOrNull()
    out += if (globalOn == null) unreadable("插件总开关", section) else HealthItem(
        "插件总开关", section, if (globalOn) "已开启" else "已关闭", globalOn,
        if (globalOn) "插件总开关已开启，启动时会自动加载已启用的插件。"
        else "插件总开关未开启，所有脚本插件都不会工作。",
        actionLabel = if (globalOn) null else openSwitch.first,
        action = if (globalOn) null else openSwitch.second,
        inactive = !globalOn,
    )

    val hookCount = runCatching { HookRegistry.get().size() }.getOrNull()
    out += if (hookCount == null) unreadable("脚本 Hook 注册", section) else HealthItem(
        "脚本 Hook 注册", section, "$hookCount 个", hookCount > 0,
        if (hookCount > 0) "已注册 $hookCount 个 Hook（脚本的消息/菜单等监听）。"
        else "0 个：脚本引导链路可能未完成。",
        actionLabel = if (hookCount > 0) null else repair.first,
        action = if (hookCount > 0) null else repair.second,
    )

    val abi = runCatching { Class.forName("me.hd.wauxv.plugin.api.callback.PluginCallBack") }.isSuccess
    out += HealthItem(
        "脚本运行库（ABI）", section, if (abi) "已加载" else "缺失", abi,
        if (abi) "插件运行时依赖的关键类已加载。"
        else "关键类缺失：插件会全部加载失败，请更新到最新版本（无法自动修复）。",
    )

    val plugins = runCatching { ScriptPluginRuntime.listPlugins(context) }.getOrNull()
    val enabledPlugins = runCatching {
        plugins?.count { ScriptPluginRuntime.isPluginEnabled(context, it.id) }
    }.getOrNull()
    out += if (plugins == null || enabledPlugins == null) unreadable("本地插件", section) else HealthItem(
        "本地插件", section, "已装 ${plugins.size} 个，已启用 $enabledPlugins 个",
        plugins.isEmpty() || enabledPlugins > 0,
        when {
            plugins.isEmpty() -> "尚未安装任何脚本插件。可到「脚本」页的在线插件市场安装。"
            enabledPlugins == 0 -> "已安装 ${plugins.size} 个插件，但一个都没启用——请在「脚本」页逐个开启。"
            else -> "已安装 ${plugins.size} 个插件，已启用 $enabledPlugins 个。"
        },
        inactive = enabledPlugins == 0,
    )

    val loadErrors = runCatching { plugins?.let { collectPluginLoadErrors(it) } }.getOrNull()
    val reloadAct: Pair<String, () -> String> = "重载全部插件" to {
        val enabled = plugins.orEmpty().filter {
            runCatching { ScriptPluginRuntime.isPluginEnabled(context, it.id) }.getOrDefault(false)
        }
        var ok = 0
        enabled.forEach { p -> runCatching { ScriptPluginRuntime.reloadPluginAsync(context, p.id) }.onSuccess { ok++ } }
        "已重载 $ok/${enabled.size} 个已启用插件"
    }
    out += if (loadErrors == null) unreadable("插件加载错误", section) else HealthItem(
        "插件加载错误", section,
        if (loadErrors.isEmpty()) "无" else loadErrors.joinToString(" ｜ "),
        loadErrors.isEmpty(),
        if (loadErrors.isEmpty()) "最近一次插件加载没有报错。"
        else "以下插件最近一次加载失败：\n" + loadErrors.joinToString("\n") + "\n可尝试重载全部插件。",
        actionLabel = if (loadErrors.isEmpty()) null else reloadAct.first,
        action = if (loadErrors.isEmpty()) null else reloadAct.second,
    )

    val server = runCatching { PluginMarketSettings.serviceUrl(context) }.getOrNull().orEmpty()
    out += HealthItem(
        "市场服务器地址", section, server.ifBlank { "为空" }, server.isNotBlank(),
        if (server.isNotBlank()) "在线插件市场服务器：$server"
        else "为空——在线插件市场不可用。到「脚本功能诊断」页切换服务器。",
    )
    return out
}

private fun hookTasks(): List<HealthItem> {
    val section = "Hook 安装任务与就绪阶段"
    val snapshot = runCatching { DexInstallScheduler.snapshot() }.getOrNull()
    val pending = snapshot.orEmpty().count { !it.installed }
    val out = mutableListOf<HealthItem>()

    val retryAll: Pair<String, () -> String> = "重排重试" to {
        DexInstallScheduler.ensureWarmupReady()
        DexInstallScheduler.retryAllPending()
        "已触发重排重试，当前待装 " + DexInstallScheduler.pendingCount() + " 个"
    }
    // A pending task appears below; do not count it again as an overview failure.
    if (snapshot == null || pending == 0) out += if (snapshot == null) unreadable("Hook 安装任务", section) else HealthItem(
        "Hook 安装任务", section, "共 ${snapshot.size} 个，待装 $pending", pending == 0,
        "模块共有 ${snapshot.size} 个需要 DexKit 解析后安装的 Hook 任务，当前待装 $pending 个。\n待装/失败的任务会让对应功能暂时失效。",
        actionLabel = if (pending == 0) null else retryAll.first,
        action = if (pending == 0) null else retryAll.second,
    )
    snapshot.orEmpty().forEach { task ->
        val ok = task.installed
        val value = if (ok) "✅ 已安装" else "⚠ ${if (task.paused) "已暂停" else "待重试"}（第 ${task.retryIndex} 次）"
        out += HealthItem(
            "· ${task.label}", section, value, ok,
            "key=${task.key}\n阶段=${task.stage}\n运行中=${task.running}\n已暂停=${task.paused}\n重试次数=${task.retryIndex}\n\n" +
                if (ok) "该 Hook 已安装完成。"
                else "该 Hook 尚未安装成功——点「重试安装」立即重排重试（推进到 WARMUP 后再执行一轮）。",
            actionLabel = if (ok) null else "重试安装",
            action = if (ok) null else retryAll.second,
        )
    }
    val level = runCatching { DexInstallScheduler.readyLevelName() }.getOrNull()
    out += if (level == null) unreadable("就绪阶段", section) else HealthItem(
        "就绪阶段", section, level, level.contains("WARMUP"),
        "阶段顺序：EARLY < BRIDGE < WARMUP。\n只有推进到 WARMUP 后，脚本级 Hook（菜单/消息监听等）才会执行。当前为 $level。",
        actionLabel = if (level.contains("WARMUP")) null else retryAll.first,
        action = if (level.contains("WARMUP")) null else retryAll.second,
    )
    return out
}

private fun anchors(): List<HealthItem> = listOf(
    anchorItem("聊天页 ChattingUI", "com.tencent.mm.ui.chatting.ChattingUI"),
    anchorItem("资料页 ContactInfoUI", "com.tencent.mm.plugin.profile.ui.ContactInfoUI"),
    anchorItem("通讯录 AddressLiveList", "com.tencent.mm.ui.contact.address.AddressLiveList"),
    anchorItem("朋友圈评论 SnsCommentFooter", "com.tencent.mm.plugin.sns.ui.SnsCommentFooter"),
    anchorItem("主界面 LauncherUI", "com.tencent.mm.ui.LauncherUI"),
    anchorItem("wcdb SQLiteDatabase", "com.tencent.wcdb.database.SQLiteDatabase"),
    anchorItem("wcdb compat SQLiteDatabase", "com.tencent.wcdb.compat.SQLiteDatabase"),
)

private fun anchorItem(name: String, className: String): HealthItem {
    val found = runCatching { Class.forName(className, false, ClassLoaders.MODULE) }.isSuccess
    return HealthItem(
        "锚点·$name", "关键类锚点",
        if (found) "已找到" else "未找到", found,
        "类 $className\n" + if (found) {
            "在当前微信版本中存在，依赖它的功能有锚点可用。"
        } else {
            "未找到——依赖它的功能在当前微信版本可能已漂移/失效，需要适配（无法自动修复）。"
        },
    )
}

private fun secretFriendSection(): List<HealthItem> {
    val section = "密友功能"
    val out = mutableListOf<HealthItem>()
    val master = SecretFriendState.isSecretFriendMasterOn()
    val openMaster: () -> String = {
        runCatching { Preferences.secretFriendMasterEnabled = true }
        "密友功能总开关已开启；若名单为空请到「密友名单管理」添加密友"
    }
    out += HealthItem(
        "密友总开关", section, if (master) "开启" else "关闭", master,
        "密友功能的总开关（在「密友功能」分类页顶部）。关闭后所有隐藏/拦截都不生效，名单保留。",
        actionLabel = if (master) null else "开启总开关",
        action = if (master) null else openMaster,
        inactive = !master,
    )
    val count = SecretFriendState.getStoredWxIds().size
    out += HealthItem(
        "密友名单人数", section, "$count", true,
        "当前密友名单共 $count 人。为 0 时不会有任何隐藏效果，请到「密友名单管理」添加密友。",
    )
    val temp = SecretFriendState.isTemporarilyShown()
    out += HealthItem(
        "密友临时解除", section, if (temp) "生效中" else "未激活", !temp,
        "临时解除期间，名单内所有人对你可见。当前：${if (temp) "生效中" else "未激活"}。",
        inactive = temp,
    )
    val faces = runCatching {
        SecretFriendDiagnostics.collectDetailRows().filter { it.section == "各隐藏面" }
    }.getOrDefault(emptyList())
    if (master && faces.isEmpty()) {
        out += unreadable("密友隐藏面生效", section)
        return out
    }
    val onFaces = faces.count { it.ok }
    out += HealthItem(
        "密友隐藏面生效", section, "$onFaces/${faces.size}", master && onFaces == faces.size,
        "13 个隐藏面里当前有 $onFaces 个处于「生效」状态。\n未生效的多为开关未开或总开关关闭；到「密友功能诊断」页可逐面查看。",
        actionLabel = "重新对账",
        action = {
            val a = runCatching { HideConversations.reconcileOnListChange() }.isSuccess
            runCatching { WeConversationApi.reloadConversations() }
            if (a) "已按当前名单重新对账并刷新会话列表" else "对账失败"
        },
        inactive = !master,
    )
    return out
}

// ---------------------------------------------------------------------------
//  修复步骤（全量）
// ---------------------------------------------------------------------------

/**
 * 一键修复（模块自检）：修复前体检 → 对症修复 → 复检 → 前后对比。
 *
 * 与脚本页保持一致：不输出一份「永远全绿」的修复记录，而是给出真实结论——
 * 修复前几项异常、修复后几项异常、哪些已解决、哪些仍然需要处理。
 */
private fun moduleRepairSteps(context: Context): List<HealthStep> {
    val before = mutableListOf<HealthItem>()
    val afterFix = mutableListOf<HealthItem>()

    val checklist = listOf(
    HealthStep("补建脚本目录") {
        val dir = runCatching { ScriptPluginRuntime.scriptDir(context) }.getOrNull()
        val ok = when {
            dir == null -> false
            dir.isDirectory -> true
            else -> dir.mkdirs() || dir.isDirectory
        }
        listOf(
            HealthItem(
                "脚本目录", "补建脚本目录", if (ok) "就绪" else "失败", ok,
                dir?.let { "目录：" + it.absolutePath + if (ok) "（已就绪）" else "（创建失败）" } ?: "无法获取脚本目录",
            )
        )
    },
    HealthStep("开启插件总开关") {
        val on = runCatching {
            HchatStorage.preferences(context, ScriptPluginSettings.PREFS_NAME)
                .getBoolean(ScriptPluginSettings.KEY_ENABLE, ScriptPluginSettings.DEFAULT_ENABLE)
        }.getOrDefault(false)
        val ok: Boolean
        val msg: String
        if (on) {
            ok = true; msg = "已是开启状态"
        } else {
            val r = runCatching { ScriptPluginRuntime.setGlobalEnabled(context, true) }
            ok = r.isSuccess
            msg = if (r.isSuccess) "已开启" else "开启失败：" + (r.exceptionOrNull()?.message ?: "未知原因")
        }
        listOf(HealthItem("插件总开关", "开启插件总开关", if (ok) "已开启" else "失败", ok, msg))
    },
    HealthStep("重建脚本引导链路") {
        val lines = runCatching { HchatScriptBootstrap.reinitializeFully() }
            .getOrElse { listOf("异常：" + (it.message ?: it.javaClass.simpleName)) }
        listOf(HealthItem("引导链路", "重建脚本引导链路", lines.joinToString("；"), true, lines.joinToString("\n")))
    },
    HealthStep("推进就绪阶段并重排全部 Hook 任务") {
        DexInstallScheduler.ensureWarmupReady()
        DexInstallScheduler.retryAllPending()
        listOf(
            HealthItem(
                "Hook 任务", "推进就绪阶段并重排全部 Hook 任务",
                "阶段=" + DexInstallScheduler.readyLevelName() + "，待装 " + DexInstallScheduler.pendingCount() + " 个", true,
                "已强制推进到 WARMUP，并把所有未装任务的计数清零后重排重试。",
            )
        )
    },
    HealthStep("重新加载全部已启用插件") {
        val plugins = runCatching { ScriptPluginRuntime.listPlugins(context) }.getOrDefault(emptyList())
        val enabled = plugins.filter {
            runCatching { ScriptPluginRuntime.isPluginEnabled(context, it.id) }.getOrDefault(false)
        }
        var ok = 0
        enabled.forEach { plugin ->
            runCatching { ScriptPluginRuntime.reloadPluginAsync(context, plugin.id) }.onSuccess { ok++ }
        }
        listOf(
            HealthItem("已启用插件", "重新加载全部已启用插件", "已重载 $ok/${enabled.size} 个", true, "重新加载了所有已启用的脚本插件。")
        )
    },
    HealthStep("密友隐藏面重新对账") {
        val ok1 = runCatching { HideConversations.reconcileOnListChange() }.isSuccess
        val ok2 = runCatching { WeConversationApi.reloadConversations() }.isSuccess
        listOf(
            HealthItem(
                "密友名单", "密友隐藏面重新对账",
                "对账=${if (ok1) "成功" else "失败"}，刷新会话=${if (ok2) "成功" else "失败"}", ok1,
                "按当前密友名单重新隐藏/恢复会话行，并刷新会话列表。",
            )
        )
    },
)

    return listOf(
        HealthStep("修复前体检") {
            before.clear()
            before += moduleHealthSteps(context)
                .flatMap { step -> runCatching { step.run() }.getOrDefault(emptyList()) }
            val bad = before.count { !it.ok && !it.inactive }
            listOf(
                HealthItem(
                    label = "修复前异常",
                    section = "修复前体检",
                    value = "$bad 项",
                    ok = true,
                    detail = "共 ${before.size} 项检测，异常 $bad 项",
                )
            )
        },
    ) + checklist + listOf(
        HealthStep("修复后复检") {
            afterFix.clear()
            afterFix += moduleHealthSteps(context)
                .flatMap { step -> runCatching { step.run() }.getOrDefault(emptyList()) }
            val bad = afterFix.count { !it.ok && !it.inactive }
            listOf(
                HealthItem(
                    label = "修复后异常",
                    section = "修复后复检",
                    value = "$bad 项",
                    ok = bad == 0,
                    detail = "共 ${afterFix.size} 项检测，异常 $bad 项",
                )
            )
        },
        HealthStep("前后对比") {
            val beforeBad = before.filter { !it.ok && !it.inactive }.map { it.label }.toSet()
            val afterBad = afterFix.filter { !it.ok && !it.inactive }.map { it.label }.toSet()
            val fixed = beforeBad - afterBad
            val remain = afterBad
            listOf(
                HealthItem(
                    label = "修复结果",
                    section = "前后对比",
                    value = if (remain.isEmpty()) "全部通过" else "仍有 ${remain.size} 项异常",
                    ok = remain.isEmpty(),
                    detail = buildString {
                        append("修复前异常 ").append(beforeBad.size).append(" 项，修复后 ")
                            .append(remain.size).append(" 项")
                        if (fixed.isNotEmpty()) append("\n已解决：").append(fixed.joinToString("、"))
                        if (remain.isNotEmpty()) append("\n仍存在：").append(remain.joinToString("、"))
                    },
                )
            )
        },
    )
}

/** 采集各插件最近一次加载失败原因（读插件目录 log.txt 尾部）。 */
private fun collectPluginLoadErrors(plugins: List<ScriptPluginRuntime.ScriptPlugin>): List<String> =
    plugins.mapNotNull { plugin ->
        val logFile = java.io.File(plugin.dir, "log.txt")
        if (!logFile.isFile) return@mapNotNull null
        val lines = logFile.readLines().takeLast(120)
        val index = lines.indexOfLast { it.contains("ERROR") }
        val okIndex = lines.indexOfLast { it.contains("插件加载成功") }
        if (index < 0 || index < okIndex) return@mapNotNull null
        val head = lines[index].substringAfter("ERROR", lines[index]).trim()
        val detail = lines.getOrNull(index + 1)?.trim().orEmpty()
        "$head $detail".trim().takeIf { it.isNotBlank() }?.let { "${plugin.displayName ?: plugin.id}: $it" }
    }
