package com.Johnny.wcx.activity.settings

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LocalTextStyle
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
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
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
import com.Johnny.wcx.utils.crash.CrashClue
import com.Johnny.wcx.utils.crash.CrashLogsManager
import com.Johnny.wcx.utils.readInlineLogOrNull
import com.Johnny.wcx.utils.readLogWindow
import com.Johnny.wcx.utils.logChunkOffsets
import com.Johnny.wcx.utils.formatBytesSize
import com.Johnny.wcx.utils.formatEpoch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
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
    val date: String? = null,
    val moduleTag: String? = null,
)

/** One visible row; a repeated message is kept once, with every original timestamp. */
private data class RunLogGroup(
    val entry: RunLogEntry,
    val repeatTimes: List<String> = emptyList(),
)

/** Keep alert filtering in the running-log presentation; never change the loaded file. */
private fun runLogAlerts(groups: List<RunLogGroup>): List<RunLogGroup> =
    groups.filter { group ->
        when (group.entry.level) {
            'W', 'E', 'A', 'F' -> true
            else -> false
        }
    }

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
private fun parseRunLog(text: String, checkActive: () -> Unit = {}): List<RunLogEntry> {
    val out = ArrayList<RunLogEntry>()
    // A file-ending newline terminates the last record, not an extra continuation line.
    // Strip just that one terminator, preserving actual blank lines inside messages.
    val body = when {
        text.endsWith("\r\n") -> text.dropLast(2)
        text.endsWith('\n') || text.endsWith('\r') -> text.dropLast(1)
        else -> text
    }
    var pending: RunLogEntry? = null
    val message = StringBuilder()
    fun finishEntry() {
        pending?.let { out.add(it.copy(message = message.toString())) }
        message.clear()
    }
    var lineIndex = 0
    for (line in body.lineSequence()) {
        if (lineIndex++ % 256 == 0) checkActive()
        if (line.isEmpty() && pending == null) continue
        val m = RUN_LOG_REGEX.matchEntire(line)
        if (m != null) {
            finishEntry()
            val (date, time, level, moduleTag, tag, msg) = m.destructured
            pending = RunLogEntry(time, level.firstOrNull(), tag.trim().ifEmpty { null }, "", date, moduleTag)
            message.append(msg)
        } else {
            if (pending == null) pending = RunLogEntry(null, null, null, "")
            if (message.isNotEmpty()) message.append('\n')
            message.append(line)
        }
    }
    finishEntry()
    return out
}

/** Keep newest-first display order and merge only adjacent, fully matching records. */
private fun groupRunLogsNewestFirst(entries: List<RunLogEntry>): List<RunLogGroup> {
    val groups = ArrayList<RunLogGroup>()
    var index = entries.lastIndex
    while (index >= 0) {
        val entry = entries[index--]
        var times: MutableList<String>? = null
        if (entry.date != null && entry.time != null && entry.level != null) {
            while (index >= 0) {
                val previous = entries[index]
                val time = previous.time ?: break
                if (entry.date != previous.date || entry.level != previous.level ||
                    entry.moduleTag != previous.moduleTag || entry.tag != previous.tag ||
                    entry.message != previous.message
                ) break
                val batch = times ?: mutableListOf(entry.time).also { times = it }
                batch.add(time)
                index--
            }
        }
        groups.add(RunLogGroup(entry, times.orEmpty()))
    }
    return groups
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

private data class LogRequest(val full: Boolean = false, val page: Long = 0L)

private class ParsedLog(
    val request: LogRequest,
    val page: Long,
    val pages: Long,
    val partial: Boolean,
    val groups: List<RunLogGroup> = emptyList(),
    val sections: List<CrashSection> = emptyList(),
    val clue: CrashClue? = null,
) {
    val paged: Boolean get() = request.full && pages > 1L
}

/** Only hold parsed rows, not a second raw copy of the loaded slice. */
private fun readSelectedLog(
    path: Path,
    kind: LogKind,
    request: LogRequest,
    checkActive: () -> Unit = {},
): ParsedLog {
    val window = readLogWindow(path, kind == LogKind.RUN, request.full, request.page)
    checkActive()
    return when (kind) {
        LogKind.RUN -> ParsedLog(
            request, window.page, window.pages, window.partialPreview,
            groups = groupRunLogsNewestFirst(parseRunLog(window.text, checkActive)),
        )
        else -> ParsedLog(
            request, window.page, window.pages, window.partialPreview,
            sections = parseCrashLog(window.text),
            clue = if (window.page == 0L && kind == LogKind.CRASH) CrashClue.read(window.text) else null,
        )
    }
}

// ---------------------------------------------------------------------------
//  File operations: share (FileProvider) + save (SAF)
// ---------------------------------------------------------------------------

/**
 * Shares a log file as a text/plain attachment. Uses WeChat's built-in FileProvider authority
 * (`<host>.external.fileprovider`, whose paths cover external + root storage) since this activity
 * runs inside the host process. Only small files can safely fall back to complete inline text.
 */
private suspend fun shareLogFile(context: Context, file: Path) {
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
        WeLogger.w(LOGS_TAG, "FileProvider share failed", it)
        val text = withContext(Dispatchers.IO) { runCatching { readInlineLogOrNull(file) }.getOrNull() }
        if (text == null) {
            showToastSuspend("无法直接分享此文件，请先保存完整日志再分享")
            return
        }
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, f.name)
            putExtra(Intent.EXTRA_TEXT, text)
        }
    }
    val chooser = Intent.createChooser(sendIntent, "分享日志")
        .apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    runCatching { context.startActivity(chooser) }
        .onFailure {
            WeLogger.e(LOGS_TAG, "failed to launch share chooser", it)
            showToastSuspend("未能打开分享菜单，请尝试保存文件")
        }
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
fun LogsPager(visible: Boolean = true) {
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
    val topJumpRequests = remember { LogKind.entries.map { mutableIntStateOf(0) } }
    val bottomJumpRequests = remember { LogKind.entries.map { mutableIntStateOf(0) } }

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
        currentFile?.let { scope.launch { shareLogFile(context, it) } }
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
                            onClick = { topJumpRequests[kind.ordinal].intValue++ },
                        ),
                        DropdownItem(
                            text = "转到底部",
                            icon = { m -> Icon(MaterialSymbols.Outlined.Vertical_align_bottom, null, m) },
                            onClick = { bottomJumpRequests[kind.ordinal].intValue++ },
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
                visible = visible && k == kind,
                listState = listStates[k.ordinal],
                topJumpRequest = topJumpRequests[k.ordinal].intValue,
                bottomJumpRequest = bottomJumpRequests[k.ordinal].intValue,
                refreshKey = refreshKey,
                isRefreshing = isRefreshing,
                onRefreshingChange = { if (k == kind) isRefreshing = it },
                onRefreshRequested = { refreshKey++ },
                onCurrentFileChange = { if (k == kind) currentFile = it },
                onSave = { saveLogFile(context, it) },
                onShare = { scope.launch { shareLogFile(context, it) } },
            )
        }
    }
}

@Composable
private fun LogTabContent(
    kind: LogKind,
    visible: Boolean,
    listState: LazyListState,
    topJumpRequest: Int,
    bottomJumpRequest: Int,
    refreshKey: Int,
    isRefreshing: Boolean,
    onRefreshingChange: (Boolean) -> Unit,
    onRefreshRequested: () -> Unit,
    onCurrentFileChange: (Path?) -> Unit,
    onSave: (Path) -> Unit,
    onShare: (Path) -> Unit,
) {
    // Files available for this tab, newest first.
    var files by remember(kind) { mutableStateOf<List<Path>>(emptyList()) }
    var selectedIndex by rememberSaveable(kind) { mutableIntStateOf(0) }
    // A failed file listing and an empty directory are different states.
    var listFailed by remember(kind) { mutableStateOf(false) }
    // Whether the file listing has completed at least once; keeps the spinner up on first open
    // until we actually know whether there are files (the selected file is null until then).
    var listed by remember(kind) { mutableStateOf(false) }

    // (Re)list files whenever the tab is shown or a refresh is requested.
    LaunchedEffect(kind, refreshKey) {
        val result = withContext(Dispatchers.IO) { runCatching { logFiles(kind) } }
        listFailed = result.isFailure
        files = result.getOrDefault(emptyList())
        if (selectedIndex >= files.size) selectedIndex = 0
        listed = true
    }

    val selectedFile = files.getOrNull(selectedIndex)
    var request by remember(selectedFile) { mutableStateOf(LogRequest()) }
    val showFull = request.full
    var handledJump by remember(kind) { mutableIntStateOf(bottomJumpRequest) }
    var handledTop by remember(kind) { mutableIntStateOf(topJumpRequest) }
    var result by remember(selectedFile, request, refreshKey) { mutableStateOf<Result<ParsedLog>?>(null) }
    LaunchedEffect(selectedFile) { onCurrentFileChange(selectedFile) }

    // A new selection/request owns its own result. Cancellation never publishes stale data,
    // and the small overview doesn't pay the cost of loading or parsing the complete file.
    LaunchedEffect(selectedFile, request, refreshKey, listed) {
        if (!listed) return@LaunchedEffect
        if (selectedFile != null) {
            val pageRequest = request
            result = withContext(Dispatchers.IO) {
                runCatching { readSelectedLog(selectedFile, kind, pageRequest) { ensureActive() } }
                    .onFailure { if (it is CancellationException) throw it }
            }
        }
        onRefreshingChange(false)
    }
    val loaded = result?.getOrNull()
    val fileLoading = !listed || (selectedFile != null && result == null)
    val readFailure = result?.isFailure == true
    val runGroups = loaded?.groups.orEmpty()
    val crashSections = loaded?.sections.orEmpty()
    val rowCount = when {
        kind == LogKind.RUN -> runGroups.size
        else -> crashSections.size
    }
    val total = remember(kind, runGroups, crashSections) {
        if (kind == LogKind.RUN) runGroups.sumOf { maxOf(1, it.repeatTimes.size) }
        else crashSections.size
    }
    val runAlerts = remember(runGroups) { runLogAlerts(runGroups) }
    val alertCount = remember(runAlerts) { runAlerts.sumOf { maxOf(1, it.repeatTimes.size) } }
    val hasKnownRunLevel = remember(runGroups) { runGroups.any { it.entry.level != null } }
    val runOverview = kind == LogKind.RUN && !showFull

    val pullState = rememberPullToRefreshState()
    val scrollBehavior = MiuixScrollBehavior()
    val scope = rememberCoroutineScope()
    fun openPage(next: LogRequest) {
        handledJump = bottomJumpRequest
        handledTop = topJumpRequest
        request = next
        scope.launch { listState.scrollToItem(0) }
    }
    fun setFullMode(full: Boolean) = openPage(LogRequest(full))

    // Menu actions address the entire file, not only the currently visible page.
    LaunchedEffect(visible, topJumpRequest, handledTop) {
        if (!visible || topJumpRequest == handledTop) return@LaunchedEffect
        openPage(LogRequest(showFull))
    }
    LaunchedEffect(visible, bottomJumpRequest, handledJump, fileLoading, selectedFile, loaded) {
        if (!visible || bottomJumpRequest == handledJump || fileLoading) return@LaunchedEffect
        if (selectedFile != null && loaded != null) {
            if (!showFull || loaded.page != loaded.pages - 1L) {
                request = LogRequest(full = true, page = Long.MAX_VALUE)
                return@LaunchedEffect
            }
            if (rowCount > 0) {
                val last = rowCount + 1 // picker and summary occupy the first two slots
                snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > last }
                listState.scrollToItem(last)
            }
        }
        handledJump = bottomJumpRequest
    }
    BackHandler(enabled = visible && showFull) { setFullMode(false) }

    Column(Modifier.fillMaxSize()) {
        PullToRefresh(
            isRefreshing = isRefreshing || fileLoading,
            onRefresh = { onRefreshingChange(true); onRefreshRequested() },
            pullToRefreshState = pullState,
            contentPadding = PaddingValues(0.dp),
            topAppBarScrollBehavior = scrollBehavior,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val overviewCount = if (runOverview && rowCount > 0) runAlerts.size else rowCount
                val visibleRows = if (showFull) rowCount
                    else logOverviewRows(maxHeight.value, LocalDensity.current.fontScale, overviewCount)
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().scrollEndHaptic().overScrollVertical(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    overscrollEffect = null,
                ) {
                    item(key = "picker") {
                        if (selectedFile != null) {
                            FileSelector(files, selectedFile, refreshKey) {
                                selectedIndex = it
                                setFullMode(false)
                            }
                        }
                    }
                    item(key = "summary") {
                        if (selectedFile != null && loaded != null && (rowCount > 0 || loaded.paged || loaded.partial)) {
                            val unit = if (kind == LogKind.RUN) "组" else "段"
                            Row(
                                Modifier.fillMaxWidth().padding(start = 3.dp, end = 3.dp, top = 5.dp, bottom = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                DashboardText(
                                    when {
                                        loaded.paged -> "完整日志 · 分页查看"
                                        showFull -> "完整日志"
                                        runOverview && visibleRows == 0 -> "警告与错误"
                                        runOverview -> "最近 ${visibleRows} 组警告与错误"
                                        else -> "报告前 ${visibleRows} ${unit}"
                                    },
                                    Modifier.weight(1f), color = Dashboard.muted,
                                    fontSize = 12.sp, lineHeight = 18.sp,
                                )
                                DashboardText(
                                    when {
                                        loaded.partial && runOverview -> "最近 128 KB 内 ${alertCount} 条"
                                        loaded.partial -> "报告开头 30 KB"
                                        loaded.paged -> "本页 ${total} ${if (kind == LogKind.RUN) "条" else "段"}"
                                        runOverview -> "共 ${alertCount} 条"
                                        else -> "共 ${total} ${if (kind == LogKind.RUN) "条" else "段"}"
                                    },
                                    color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp,
                                )
                            }
                            if (loaded.paged) LogPageButtons(loaded) { openPage(LogRequest(true, it)) }
                        }
                    }
                    if (files.isEmpty()) {
                        if (listed) item(key = "empty-files") {
                            LogsEmpty(if (listFailed) "无法读取日志列表，请刷新重试" else "暂无${LOG_TABS[kind.ordinal].first}")
                        }
                    } else if (!fileLoading && readFailure) {
                        item(key = "read-error") { LogsEmpty("无法读取此日志，请刷新后重新选择文件") }
                    } else when (kind) {
                        LogKind.RUN -> {
                            if (!fileLoading && visibleRows == 0) {
                                val message = when {
                                    loaded?.partial == true -> "最近片段未发现警告或错误，可查看完整日志"
                                    loaded?.paged == true -> "本页没有可显示的记录"
                                    rowCount == 0 -> "此日志文件为空"
                                    !hasKnownRunLevel -> "无法识别日志级别，请查看完整日志"
                                    else -> "未发现警告或错误"
                                }
                                item(key = "empty-run") { LogsEmpty(message) }
                            }
                            val displayedGroups = if (runOverview) runAlerts else runGroups
                            items(visibleRows, key = { "run-${selectedFile?.name}-$showFull-$it" }) { i ->
                                val group = displayedGroups[i]
                                val entry = group.entry
                                val (level, tile) = when (entry.level) {
                                    'E', 'A', 'F' -> "错误" to Tile.Red
                                    'W' -> "警告" to Tile.Orange
                                    'D' -> "调试" to Tile.Blue
                                    'V' -> "详细" to Tile.Purple
                                    else -> "信息" to Tile.Green
                                }
                                LogRow(
                                    i, visibleRows, level, tile, entry.tag, entry.time, entry.message,
                                    repeatTimes = group.repeatTimes,
                                )
                            }
                        }
                        LogKind.CRASH, LogKind.NATIVE -> {
                            if (rowCount == 0 && !fileLoading) {
                                item(key = "empty-crash") {
                                    LogsEmpty(if (loaded?.partial == true || loaded?.paged == true) "本段没有可显示的内容" else "此日志文件为空")
                                }
                            }
                            items(visibleRows, key = { "crash-${selectedFile?.name}-$showFull-$it" }) { i ->
                                val section = crashSections[i]
                                val clue = if (i == 0) loaded?.clue else null
                                LogRow(
                                    i, visibleRows, "崩溃", Tile.Red, section.title, null, section.body,
                                    preview = clue?.let { "初步线索：${it.title}" },
                                )
                            }
                        }
                    }
                    if (loaded?.paged == true && rowCount > 3) {
                        item(key = "pages-end") { LogPageButtons(loaded) { openPage(LogRequest(true, it)) } }
                    }
                }
            }
        }
        if (selectedFile != null) {
            LogFooter(
                showFull = showFull,
                canToggle = showFull || rowCount > 0 || loaded?.partial == true,
                onToggle = { setFullMode(!showFull) },
                onSave = { onSave(selectedFile) },
                onShare = { onShare(selectedFile) },
            )
        }
    }
}

/** Estimate collapsed card room after the file picker and summary; retain normal type size. */
private fun logOverviewRows(viewportDp: Float, fontScale: Float, entries: Int): Int {
    if (entries <= 0) return 0
    val scale = fontScale.coerceAtLeast(1f)
    val reserved = 14f + 82f * scale
    val row = 70f + 42f * (scale - 1f)
    return ((viewportDp - reserved) / row).toInt().coerceIn(1, minOf(4, entries))
}

@Composable
private fun LogPageButtons(log: ParsedLog, go: (Long) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (log.page > 0) FileButton("上一页", WcxIcons.ChevronLeft, Modifier.weight(1f)) { go(log.page - 1L) }
        else Spacer(Modifier.weight(1f))
        DashboardText(
            "${log.page + 1} / ${log.pages}", Modifier.padding(horizontal = 12.dp),
            color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp,
        )
        if (log.page + 1 < log.pages) FileButton("下一页", WcxIcons.ChevronRight, Modifier.weight(1f)) { go(log.page + 1L) }
        else Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun LogFooter(
    showFull: Boolean,
    canToggle: Boolean,
    onToggle: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().background(Dashboard.canvas)) {
        DashboardDivider(0.dp)
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 8.dp)) {
            if (canToggle) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                        .background(Dashboard.pill).clickable(role = Role.Button, onClick = onToggle)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DashboardIcon(
                        if (showFull) WcxIcons.ChevronLeft else WcxIcons.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp).then(if (showFull) Modifier else Modifier.rotate(90f)),
                        tint = Dashboard.onPill,
                    )
                    Spacer(Modifier.width(6.dp))
                    DashboardText(
                        if (showFull) "返回概览" else "查看完整日志",
                        color = Dashboard.onPill, fontSize = 14.sp, lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FileButton("保存文件", WcxIcons.Download, Modifier.weight(1f), onSave)
                FileButton("分享文件", WcxIcons.Share2, Modifier.weight(1f), onShare)
            }
            DashboardText(
                "分享前请检查日志中是否包含聊天内容或账号信息。",
                Modifier.padding(start = 3.dp, end = 3.dp, top = 6.dp),
                color = Dashboard.muted, fontSize = 11.sp, lineHeight = 16.sp, letterSpacing = 0.sp,
            )
        }
    }
}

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
private fun LogRow(
    index: Int,
    total: Int,
    level: String,
    tile: Tile,
    tag: String?,
    time: String?,
    message: String,
    repeatTimes: List<String> = emptyList(),
    preview: String? = null,
) {
    var expanded by remember(message, tag, time, repeatTimes.size) { mutableStateOf(false) }
    val top = if (index == 0) 20.dp else 0.dp
    val bottom = if (index == total - 1) 20.dp else 0.dp
    // Keep the two-character level and the divider aligned even at larger font scales.
    val density = LocalDensity.current
    val badgeWidth = with(density) { 11.sp.toDp() * 2 } + 12.dp
    val metaHeight = with(density) { 22.sp.toDp() }
    val rowInset = 13.dp
    val badgeGap = 15.dp
    val levelColor = when {
        Dashboard.themed -> tile.tint
        tile == Tile.Green -> Color(0xFF006C56)
        tile == Tile.Orange -> Color(0xFF9A5200)
        else -> tile.tint
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
            .background(Dashboard.card).clickable { expanded = !expanded },
    ) {
        if (index != 0) DashboardDivider(rowInset + badgeWidth + badgeGap)
        Row(Modifier.fillMaxWidth().heightIn(min = if (index == 0) 70.dp else 69.dp)
            .padding(horizontal = rowInset, vertical = 12.dp)) {
            Box(
                Modifier.width(badgeWidth).heightIn(min = metaHeight).background(tile.fill, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                DashboardText(level, color = levelColor, fontSize = 11.sp, letterSpacing = 0.sp,
                    fontWeight = FontWeight.SemiBold, lineHeight = 16.sp, maxLines = 1)
            }
            Spacer(Modifier.width(badgeGap))
            Column(Modifier.weight(1f)) {
                val stamp = if (expanded) time else time?.take(5)
                val meta = listOfNotNull(stamp, tag?.takeIf { it.isNotBlank() }).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DashboardText(
                            meta, Modifier.weight(1f), color = Dashboard.muted, fontSize = 12.sp, lineHeight = 22.sp,
                            style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                            fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, letterSpacing = 0.sp,
                            maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (repeatTimes.isNotEmpty()) {
                            Spacer(Modifier.width(6.dp))
                            DashboardText(
                                "× ${repeatTimes.size}",
                                Modifier.background(Dashboard.track, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                color = Dashboard.ink, fontSize = 11.sp, lineHeight = 16.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                }
                if (expanded) {
                    LogBody(message)
                    if (repeatTimes.isNotEmpty()) {
                        DashboardText(
                            "出现时间（最新在前）", Modifier.padding(top = 8.dp, bottom = 4.dp),
                            color = Dashboard.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        )
                        LazyColumn(
                            Modifier.fillMaxWidth().heightIn(max = 144.dp)
                                .background(Dashboard.canvas, RoundedCornerShape(8.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            items(repeatTimes.size) { occurrence ->
                                DashboardText(
                                    repeatTimes[occurrence], Modifier.padding(vertical = 2.dp),
                                    color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                    }
                } else {
                    DashboardText(preview ?: message.take(256), color = Dashboard.ink, fontSize = 13.sp, lineHeight = 20.sp,
                        letterSpacing = 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(Modifier.width(16.dp).height(metaHeight), contentAlignment = Alignment.Center) {
                DashboardIcon(WcxIcons.ChevronRight, if (expanded) "折叠" else "展开",
                    Modifier.size(14.dp).rotate(if (expanded) 90f else 0f), tint = Dashboard.muted)
            }
        }
    }
}

@Composable
private fun LogBody(message: String) {
    @Composable
    fun Paragraph(text: String) {
        SelectionContainer {
            DashboardText(text, fontFamily = FontFamily.Monospace, color = Dashboard.ink,
                fontSize = 13.sp, lineHeight = 20.sp)
        }
    }
    if (message.length <= 2048) {
        Paragraph(message)
        return
    }
    val offsets = remember(message) { logChunkOffsets(message) }
    DashboardText("长内容，滑动查看", color = Dashboard.muted, fontSize = 11.sp, lineHeight = 17.sp)
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
        items(offsets.lastIndex) { i ->
            Paragraph(message.substring(offsets[i], offsets[i + 1]))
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
