package com.Johnny.wcx.activity.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text as DashboardText
import androidx.compose.material3.Icon as DashboardIcon
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import com.Johnny.wcx.ui.dashboard.*
import java.time.LocalDate
import java.time.ZoneId
import top.yukonga.miuix.kmp.window.WindowDialog
import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Delete_sweep
import com.composables.icons.materialsymbols.outlined.Refresh
import com.composables.icons.materialsymbols.outlined.Vertical_align_bottom
import com.composables.icons.materialsymbols.outlined.Vertical_align_top
import com.Johnny.wcx.activity.TransparentActivity
import com.Johnny.wcx.utils.HostInfo
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToastSuspend
import com.Johnny.wcx.utils.crash.CrashLogsManager
import com.Johnny.wcx.utils.formatBytesSize
import com.Johnny.wcx.utils.formatEpoch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.menu.WindowIconDropdownMenu
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import java.nio.file.Path
import kotlin.io.path.fileSize
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.name
import kotlin.io.path.readText

private const val LOGS_TAG = "SettingsActivity"

/** Which log kind a page is showing. */
private enum class LogKind { RUN, CRASH, NATIVE }

// ---------------------------------------------------------------------------
//  Parsed models
// ---------------------------------------------------------------------------

/** One run-log entry: a header line plus any continuation (stack-trace) lines folded into [message]. */
private data class RunLogEntry(
    val time: String?,
    val level: Char?,
    val tag: String?,
    val message: String,
)

/** One crash-report section: a "==== Title ====" block and the body lines beneath it. */
private data class CrashSection(
    val title: String,
    val body: String,
)

// WeLogger writes each entry as: "$ts $level/$TAG $tag: $msg"
//   ts    = yyyy-MM-dd HH:mm:ss.SSS
//   level = one of V D I W E A
//   $TAG  = BuildConfig.TAG (the module tag), $tag = caller tag
// e.g. "2026-07-05 14:30:22.123 E/WeKit AggregateChats: something failed"
// Groups: 1=date 2=time(+ms) 3=level 4=moduleTag 5=callerTag 6=message
private val RUN_LOG_REGEX = Regex(
    """^(\d{4}-\d{2}-\d{2}) (\d{2}:\d{2}:\d{2}\.\d{3}) ([VDIWEAF])/(\S+)\s+([^:]*): (.*)$""",
)

/**
 * Parses raw run-log lines into [RunLogEntry] cards. A line matching [RUN_LOG_REGEX] starts a new
 * card; any other line (stack-trace continuation, multi-line message) folds into the previous card
 * so multi-line entries stay together. Leading orphan lines become metadata-less cards.
 */
private fun parseRunLog(text: String): List<RunLogEntry> {
    val out = ArrayList<RunLogEntry>()
    for (line in text.lineSequence()) {
        if (line.isEmpty() && out.isEmpty()) continue
        val m = RUN_LOG_REGEX.matchEntire(line)
        when {
            m != null -> {
                val (_, time, level, _, tag, msg) = m.destructured
                out.add(
                    RunLogEntry(
                        time = time,
                        level = level.firstOrNull(),
                        tag = tag.trim().ifEmpty { null },
                        message = msg,
                    ),
                )
            }

            out.isNotEmpty() -> {
                val prev = out.removeAt(out.size - 1)
                out.add(prev.copy(message = if (prev.message.isEmpty()) line else prev.message + "\n" + line))
            }

            else -> out.add(RunLogEntry(time = null, level = null, tag = null, message = line))
        }
    }
    return out
}

/**
 * Splits a crash report into [CrashSection] cards. The report format (see CrashInfoCollector) is a
 * sequence of `"===="` fenced blocks: a fence line, a title line, a fence line, then the body up to
 * the next fence. Any preamble before the first section becomes its own untitled card.
 */
private fun parseCrashLog(text: String): List<CrashSection> {
    val lines = text.lines()
    val fence = "========================================"
    val out = ArrayList<CrashSection>()

    var i = 0
    val preamble = StringBuilder()
    // Collect anything before the first fenced title as a preamble card.
    while (i < lines.size && !(lines[i] == fence && i + 2 < lines.size && lines[i + 2] == fence)) {
        preamble.appendLine(lines[i]); i++
    }
    val pre = preamble.toString().trim()
    if (pre.isNotEmpty()) out.add(CrashSection(title = "", body = pre))

    while (i < lines.size) {
        // Expect: fence / title / fence / body...
        if (lines[i] == fence && i + 2 < lines.size && lines[i + 2] == fence) {
            val title = lines[i + 1].trim()
            i += 3
            val body = StringBuilder()
            while (i < lines.size && !(lines[i] == fence && i + 2 < lines.size && lines[i + 2] == fence)) {
                body.appendLine(lines[i]); i++
            }
            out.add(CrashSection(title = title, body = body.toString().trim()))
        } else {
            i++
        }
    }
    return out
}

// ---------------------------------------------------------------------------
//  File operations: share (FileProvider) + save (SAF)
// ---------------------------------------------------------------------------

/**
 * Shares a log file as a text/plain attachment. Uses WeChat's built-in FileProvider authority
 * (`<host>.external.fileprovider`, whose paths cover external + root storage) since this activity
 * runs inside the host process. Falls back to sharing the file's text inline if the provider throws.
 */
private fun shareLogFile(context: Context, file: Path) {
    val f = file.toFile()
    val authority = "${HostInfo.packageName}.external.fileprovider"
    val sendIntent = runCatching {
        val uri = FileProvider.getUriForFile(context, authority, f)
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, f.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }.getOrElse {
        WeLogger.w(LOGS_TAG, "FileProvider share failed, falling back to inline text", it)
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, f.name)
            putExtra(Intent.EXTRA_TEXT, runCatching { file.readText() }.getOrDefault(""))
        }
    }
    val chooser = Intent.createChooser(sendIntent, "分享日志")
        .apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    runCatching { context.startActivity(chooser) }
        .onFailure { WeLogger.e(LOGS_TAG, "failed to launch share chooser", it) }
}

/**
 * Opens the system document creator so the user can save a copy of [file] wherever they choose,
 * mirroring the config-export flow in SettingsActivity.
 */
private fun saveLogFile(context: Context, file: Path) {
    TransparentActivity.launch(context) {
        val launcher = registerForActivityResult(
            ActivityResultContracts.CreateDocument("text/plain"),
        ) { uri ->
            if (uri == null) {
                finish(); return@registerForActivityResult
            }
            lifecycleScope.launch(Dispatchers.IO) {
                runCatching {
                    contentResolver.openOutputStream(uri, "w")!!.use { out ->
                        file.toFile().inputStream().use { it.copyTo(out) }
                    }
                }.onFailure {
                    WeLogger.e(LOGS_TAG, "failed to save log", it)
                    showToastSuspend("保存失败!")
                }.onSuccess { showToastSuspend("保存成功") }
                withContext(Dispatchers.Main) { finish() }
            }
        }
        launcher.launch(file.name)
    }
}

private fun logFiles(kind: LogKind): List<Path> = when (kind) {
    LogKind.RUN -> WeLogger.allLogFiles
    LogKind.CRASH, LogKind.NATIVE -> CrashLogsManager.crashLogs(native = kind == LogKind.NATIVE)
}

private val LOG_TABS = listOf("运行日志" to LogKind.RUN, "崩溃日志" to LogKind.CRASH, "原生崩溃" to LogKind.NATIVE)

// ---------------------------------------------------------------------------
//  Page 3 — Logs
// ---------------------------------------------------------------------------

@Composable
fun LogsPager() {
    val context = LocalComponentActivity.current
    val scope = rememberCoroutineScope()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val kind = LOG_TABS[selectedTab].second

    // One LazyListState per tab, retained across refreshes so scroll position survives a reload.
    val runListState = rememberLazyListState()
    val crashListState = rememberLazyListState()
    val nativeListState = rememberLazyListState()
    val listStates = listOf(runListState, crashListState, nativeListState)
    val listState = listStates[kind.ordinal]

    // Bumping this key forces the visible tab to re-list its files and re-read the selection.
    var refreshKey by remember { mutableIntStateOf(0) }
    // The file currently selected in the visible tab, hoisted so the toolbar can share/save it.
    var currentFile by remember(kind) { mutableStateOf<Path?>(null) }
    var clearTarget by remember { mutableStateOf<Pair<LogKind, Int>?>(null) }
    clearTarget?.let { (target, count) ->
        val label = LOG_TABS[target.ordinal].first
        MiuixConfirmDialog(
            show = true,
            title = "清空全部$label？",
            message = "将删除本类所有日期的日志，当前共 $count 个文件。此操作无法撤销，其他类别不受影响。",
            confirmText = "确认清空",
            onDismiss = { clearTarget = null },
            onConfirm = {
                clearTarget = null
                scope.launch {
                    withContext(Dispatchers.IO) {
                        when (target) {
                            LogKind.RUN -> WeLogger.clearRunLogs()
                            LogKind.CRASH, LogKind.NATIVE -> CrashLogsManager.clearCrashLogs(native = target == LogKind.NATIVE)
                        }
                    }
                    refreshKey++
                }
            },
        )
    }
    var isRefreshing by remember { mutableStateOf(false) }

    val save: () -> Unit = {
        currentFile?.let { saveLogFile(context, it) }
            ?: scope.launch { showToastSuspend("暂无可保存的日志") }
    }
    val share: () -> Unit = {
        currentFile?.let { shareLogFile(context, it) }
            ?: scope.launch { showToastSuspend("暂无可分享的日志") }
    }
    Column(Modifier.fillMaxSize().background(Dashboard.canvas)) {
        DashboardHeader("日志") {
            val menuEntry = remember(listState) {
                DropdownEntry(
                    items = listOf(
                        DropdownItem(
                            text = "刷新",
                            icon = { m -> Icon(MaterialSymbols.Outlined.Refresh, null, m) },
                            onClick = { refreshKey++ },
                        ),
                        DropdownItem(
                            text = "转到顶部",
                            icon = { m -> Icon(MaterialSymbols.Outlined.Vertical_align_top, null, m) },
                            onClick = { scope.launch { listState.animateScrollToItem(0) } },
                        ),
                        DropdownItem(
                            text = "转到底部",
                            icon = { m -> Icon(MaterialSymbols.Outlined.Vertical_align_bottom, null, m) },
                            onClick = {
                                scope.launch {
                                    val end = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                    listState.animateScrollToItem(end)
                                }
                            },
                        ),
                        DropdownItem(
                            text = "保存文件",
                            icon = { m -> Icon(WcxIcons.Download, null, m) },
                            onClick = { save() },
                        ),
                        DropdownItem(
                            text = "分享文件",
                            icon = { m -> Icon(WcxIcons.Share2, null, m) },
                            onClick = { share() },
                        ),
                        DropdownItem(
                            text = "清空本类全部日志",
                            icon = { m -> Icon(MaterialSymbols.Outlined.Delete_sweep, null, m) },
                            onClick = {
                                scope.launch {
                                    val count = withContext(Dispatchers.IO) {
                                        runCatching { logFiles(kind).size }.getOrNull()
                                    }
                                    if (LOG_TABS[selectedTab].second != kind) return@launch
                                    when (count) {
                                        null -> showToastSuspend("无法读取日志文件列表")
                                        0 -> showToastSuspend("本类暂无日志")
                                        else -> clearTarget = kind to count
                                    }
                                }
                            },
                        ),
                    ),
                )
            }
            WindowIconDropdownMenu(entry = menuEntry) {
                Icon(
                    imageVector = WcxIcons.Ellipsis,
                    contentDescription = "菜单",
                    tint = Dashboard.ink,
                )
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            DashboardSegments(LOG_TABS.map { it.first }, selectedTab) { index ->
                if (index != selectedTab) {
                    currentFile = null
                    selectedTab = index
                }
            }
        }
        Crossfade(
            targetState = kind, modifier = Modifier.weight(1f),
            animationSpec = tween(200), label = "logKind",
        ) { k ->
            LogTabContent(
                kind = k,
                listState = listStates[k.ordinal],
                refreshKey = refreshKey,
                isRefreshing = isRefreshing,
                onRefreshingChange = { if (k == kind) isRefreshing = it },
                onRefreshRequested = { refreshKey++ },
                onCurrentFileChange = { if (k == kind) currentFile = it },
                onSave = save,
                onShare = share,
            )
        }
    }
}

@Composable
private fun LogTabContent(
    kind: LogKind,
    listState: LazyListState,
    refreshKey: Int,
    isRefreshing: Boolean,
    onRefreshingChange: (Boolean) -> Unit,
    onRefreshRequested: () -> Unit,
    onCurrentFileChange: (Path?) -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    // Files available for this tab, newest first.
    var files by remember(kind) { mutableStateOf<List<Path>>(emptyList()) }
    var selectedIndex by rememberSaveable(kind) { mutableIntStateOf(0) }
    // Parsed content of the selected file (type depends on kind).
    var runEntries by remember(kind) { mutableStateOf<List<RunLogEntry>>(emptyList()) }
    var crashSections by remember(kind) { mutableStateOf<List<CrashSection>>(emptyList()) }
    var loading by remember(kind) { mutableStateOf(true) }
    // Whether the file listing has completed at least once; keeps the spinner up on first open
    // until we actually know whether there are files (the selected file is null until then).
    var listed by remember(kind) { mutableStateOf(false) }

    // (Re)list files whenever the tab is shown or a refresh is requested.
    LaunchedEffect(kind, refreshKey) {
        val result = withContext(Dispatchers.IO) { runCatching { logFiles(kind) }.getOrDefault(emptyList()) }
        files = result
        if (selectedIndex >= result.size) selectedIndex = 0
        listed = true
    }

    val selectedFile = files.getOrNull(selectedIndex)
    LaunchedEffect(selectedFile) { onCurrentFileChange(selectedFile) }

    // Read + parse the selected file off the main thread. refreshKey re-reads the same file;
    // `listed` gates the empty case so the spinner doesn't flash off before listing finishes.
    LaunchedEffect(selectedFile, refreshKey, listed) {
        loading = true
        if (selectedFile == null) {
            runEntries = emptyList(); crashSections = emptyList()
            // Only settle to "not loading" once listing is done and there is genuinely no file.
            if (listed) {
                loading = false
                onRefreshingChange(false)
            }
            return@LaunchedEffect
        }
        val text = withContext(Dispatchers.IO) { readLog(selectedFile) }
        when (kind) {
            LogKind.RUN -> runEntries = withContext(Dispatchers.Default) { parseRunLog(text).asReversed() }
            LogKind.CRASH, LogKind.NATIVE -> crashSections = withContext(Dispatchers.Default) { parseCrashLog(text) }
        }
        loading = false
        onRefreshingChange(false)
    }

    val pullState = rememberPullToRefreshState()
    val scrollBehavior = MiuixScrollBehavior()
    val scope = rememberCoroutineScope()
    PullToRefresh(
        isRefreshing = isRefreshing || loading,
        onRefresh = { onRefreshingChange(true); onRefreshRequested() },
        pullToRefreshState = pullState,
        contentPadding = PaddingValues(0.dp),
        topAppBarScrollBehavior = scrollBehavior,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().scrollEndHaptic().overScrollVertical(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
            overscrollEffect = null,
        ) {
            item(key = "picker") {
                if (selectedFile != null) {
                    FileSelector(files, selectedFile, refreshKey) {
                        selectedIndex = it
                        scope.launch { listState.scrollToItem(0) }
                    }
                }
            }
            if (files.isEmpty()) {
                if (listed) item(key = "empty-files") { LogsEmpty("暂无${LOG_TABS[kind.ordinal].first}") }
            } else when (kind) {
                LogKind.RUN -> {
                    if (runEntries.isEmpty() && !loading) item(key = "empty-run") { LogsEmpty("此日志文件为空") }
                    items(runEntries.size, key = { "run-$it" }) { i ->
                        val entry = runEntries[i]
                        val (level, tile) = when (entry.level) {
                            'E', 'A', 'F' -> "错误" to Tile.Red
                            'W' -> "警告" to Tile.Orange
                            'D' -> "调试" to Tile.Blue
                            'V' -> "详细" to Tile.Purple
                            else -> "信息" to Tile.Green
                        }
                        LogRow(i, runEntries.size, level, tile, entry.tag, entry.time, entry.message)
                    }
                }
                LogKind.CRASH, LogKind.NATIVE -> {
                    if (crashSections.isEmpty() && !loading) item(key = "empty-crash") { LogsEmpty("此日志文件为空") }
                    items(crashSections.size, key = { "crash-$it" }) { i ->
                        val section = crashSections[i]
                        LogRow(i, crashSections.size, "崩溃", Tile.Red, section.title, null, section.body)
                    }
                }
            }
            if (selectedFile != null) {
                item(key = "file-actions") {
                    Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FileButton("保存文件", WcxIcons.Download, Modifier.weight(1f), onSave)
                        FileButton("分享文件", WcxIcons.Share2, Modifier.weight(1f), onShare)
                    }
                    DashboardText(
                        "分享前请检查日志中是否包含聊天内容或账号信息。",
                        Modifier.padding(horizontal = 6.dp, vertical = 12.dp),
                        color = Dashboard.muted, fontSize = 13.sp, lineHeight = 19.sp, letterSpacing = 0.sp,
                    )
                }
            }
        }
    }
}

/** Reads the full log file (modern devices handle multi-MB logs fine). */
private fun readLog(file: Path): String =
    runCatching { file.readText() }.getOrElse { "读取日志失败: ${it.message}" }
// ---------------------------------------------------------------------------
//  File selector + cards + empty state
// ---------------------------------------------------------------------------

@Composable
private fun FileSelector(files: List<Path>, selectedFile: Path, refreshKey: Int, onSelected: (Int) -> Unit) {
    var show by remember { mutableStateOf(false) }
    val modified by produceState<LocalDate?>(null, selectedFile, refreshKey) {
        value = withContext(Dispatchers.IO) {
            runCatching { selectedFile.getLastModifiedTime().toInstant().atZone(ZoneId.systemDefault()).toLocalDate() }.getOrNull()
        }
    }
    val label = when (modified) {
        null -> selectedFile.name
        LocalDate.now() -> "今天"
        else -> modified.toString()
    }
    DashboardSection(label, action = "切换文件", onAction = { show = true })
    if (show) {
        WindowDialog(show = true, title = "选择日志文件", onDismissRequest = { show = false }) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                items(files.size) { index ->
                    val file = files[index]
                    val detail by produceState("", file) {
                        value = withContext(Dispatchers.IO) {
                            runCatching {
                                formatBytesSize(file.fileSize()) + "  ·  " + formatEpoch(file.getLastModifiedTime().toMillis(), true)
                            }.getOrDefault("")
                        }
                    }
                    Column(Modifier.fillMaxWidth().clickable {
                        show = false
                        onSelected(index)
                    }.padding(vertical = 12.dp)) {
                        DashboardText(file.name, color = if (file == selectedFile) Dashboard.active else Dashboard.ink, fontSize = 14.sp)
                        if (detail.isNotEmpty()) DashboardText(detail, color = Dashboard.muted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun FileButton(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(14.dp)).background(Dashboard.card)
            .clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DashboardIcon(icon, null, Modifier.size(17.dp), tint = Dashboard.ink)
        Spacer(Modifier.width(7.dp))
        DashboardText(label, color = Dashboard.ink, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

@Composable
private fun LogRow(index: Int, total: Int, level: String, tile: Tile, tag: String?, time: String?, message: String) {
    var expanded by remember(message, tag, time) { mutableStateOf(false) }
    val top = if (index == 0) 20.dp else 0.dp
    val bottom = if (index == total - 1) 20.dp else 0.dp
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
            .background(Dashboard.card).clickable { expanded = !expanded },
    ) {
        if (index != 0) DashboardDivider(65.dp)
        Row(Modifier.fillMaxWidth().heightIn(min = if (index == 0) 74.dp else 73.dp)
            .padding(start = 15.dp, end = 15.dp, top = 14.dp, bottom = 14.dp)) {
            DashboardText(level, Modifier.background(tile.fill, RoundedCornerShape(7.dp))
                .padding(horizontal = 6.dp, vertical = 4.dp), color = tile.tint, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, lineHeight = 17.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val stamp = if (expanded) time else time?.take(5)
                val meta = listOfNotNull(stamp, tag?.takeIf { it.isNotBlank() }).joinToString(" · ")
                if (meta.isNotBlank()) {
                    DashboardText(meta, color = Dashboard.muted, fontSize = 12.sp, lineHeight = 20.sp,
                        fontFamily = FontFamily.Monospace, maxLines = if (expanded) Int.MAX_VALUE else 1,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                }
                if (expanded) {
                    SelectionContainer {
                        DashboardText(message, fontFamily = FontFamily.Monospace, color = Dashboard.ink,
                            fontSize = 13.sp, lineHeight = 20.sp)
                    }
                } else {
                    DashboardText(message.take(256), color = Dashboard.ink, fontSize = 13.sp, lineHeight = 20.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            DashboardIcon(WcxIcons.ChevronRight, if (expanded) "折叠" else "展开",
                Modifier.size(16.dp).rotate(if (expanded) 90f else 0f), tint = Dashboard.ink)
        }
    }
}

@Composable
private fun LogsEmpty(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 64.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}
