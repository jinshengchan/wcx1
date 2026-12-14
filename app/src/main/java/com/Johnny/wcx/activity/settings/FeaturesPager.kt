package com.Johnny.wcx.activity.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon as DashboardIcon
import androidx.compose.material3.IconButton as DashboardIconButton
import androidx.compose.material3.TextButton as DashboardTextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text as Material3Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Arrow_back
import com.composables.icons.materialsymbols.outlined.Delete
import com.Johnny.wcx.features.items.ai.AiWorkbench
import com.Johnny.wcx.features.core.FeaturesProvider
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.features.items.easter_egg.AprilFools
import com.Johnny.wcx.features.items.easter_egg.isAprilFools
import com.Johnny.wcx.features.items.secret_friend.SecretFriendManager
import com.Johnny.wcx.features.core.BaseFeature
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToast
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.android.showToastSuspend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.LocalDate
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.graphics.vector.ImageVector
import com.Johnny.wcx.constants.Preferences
import top.yukonga.miuix.kmp.basic.Switch
import org.json.JSONArray


// ---------------------------------------------------------------------------
//  Page 1 — Features (search bar + category list)
// ---------------------------------------------------------------------------

@Composable
internal fun FeaturesPager(
    onOpenCategory: (String) -> Unit,
    onOpenFeature: (String, String) -> Unit,
    listState: androidx.compose.foundation.lazy.LazyListState,
    queryState: TextFieldState,
    focusSearch: Boolean,
    onFocused: () -> Unit,
    visible: Boolean,
    stats: FeatureStatistics,
    onFeaturesChanged: () -> Unit,
) {
    val enabled = stats.enabled
    val showAprilFools = remember { LocalDate.now().isAprilFools }

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var onlyEnabled by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(visible, focusSearch) {
        if (!visible && focused) focusManager.clearFocus()
        if (visible && focusSearch) {
            onlyEnabled = false
            listState.scrollToItem(0)
            focusRequester.requestFocus()
            onFocused()
        }
    }
    val hasInput = queryState.text.isNotEmpty()
    val query = queryState.text.toString().trim()
    val searching = query.isNotBlank()
    var submittedQuery by rememberSaveable { mutableStateOf<String?>(null) }
    val editingSearch = visible && focused
    val showResults = searching && submittedQuery == query && !editingSearch
    LaunchedEffect(query) {
        // Once edited, even retyping an earlier query must not submit it again.
        if (submittedQuery != query) submittedQuery = null
    }

    // 设置页搜索**显式排除密友功能**：避免输入任意关键词（如"隐藏"）就把密友功能暴露出来。
    // 密友入口 = 设置分类列表最后一项；分类详情页仍按 categories 正常显示全部密友开关。
    val searchableItems = remember {
        FeaturesProvider.ALL_HOOK_ITEMS
            .filterIsInstance<SwitchFeature>()
            .filter { item -> "密友功能" !in item.categories }
    }
    fun matchesFor(term: String): List<SwitchFeature> {
        if (term.isBlank()) return emptyList()
        return searchableItems.filter {
            it.name.contains(term, ignoreCase = true) ||
                    it.description.contains(term, ignoreCase = true) ||
                    (it === AiWorkbench && "AI回复助手".contains(term.replace(" ", ""), ignoreCase = true))
        }.map { if (it.name in AI_REPLY_CHILDREN) AiWorkbench else it }.distinctBy { it.name }
    }
    val filteredItems = remember(query) { matchesFor(query) }
    val suggestions = remember(query, filteredItems, showResults) {
        if (showResults) emptyList()
        else filteredItems.sortedBy {
            when {
                it.name.startsWith(query, ignoreCase = true) -> 0
                it.name.contains(query, ignoreCase = true) -> 1
                else -> 2
            }
        }.take(5).map { it.name }
    }
    val searchRevision = remember { mutableIntStateOf(0) }
    val latestFeaturesChanged = rememberUpdatedState(onFeaturesChanged)
    val refreshSearch: () -> Unit = remember(searchRevision, latestFeaturesChanged) {
        {
            searchRevision.intValue += 1
            latestFeaturesChanged.value()
        }
    }
    val searchForeground = visible && LocalWindowInfo.current.isWindowFocused
    val registeredOrdinals = remember {
        FeaturesProvider.ALL_HOOK_ITEMS.withIndex().associate { (index, item) -> item to index }
    }
    var searchHistory by remember { mutableStateOf(loadFeatureSearchHistory()) }
    val showHistory = editingSearch && !searching && searchHistory.isNotEmpty()

    fun saveHistory(next: List<String>) {
        if (next == searchHistory) return
        if (next.isEmpty()) WePrefs.remove(FEATURE_SEARCH_HISTORY_KEY)
        else WePrefs.putString(FEATURE_SEARCH_HISTORY_KEY, JSONArray(next).toString())
        searchHistory = next
    }

    fun submitSearch() {
        // The IME may commit its last character and submit before recomposition.
        val term = queryState.text.toString().trim()
        if (term.isEmpty()) return
        submittedQuery = term
        val matches = if (term == query) filteredItems else matchesFor(term)
        if (matches.isNotEmpty()) {
            saveHistory(updateFeatureSearchHistory(searchHistory, term))
        }
        focusManager.clearFocus()
        listState.requestScrollToItem(0)
    }

    fun fillSearchTerm(term: String) {
        queryState.edit {
            replace(0, length, term)
            selection = TextRange(length)
        }
    }

    // A back press while searching clears the query first (after the IME's own
    // back has dismissed the keyboard) rather than exiting the module settings.
    BackHandler(enabled = visible && (hasInput || editingSearch || onlyEnabled)) {
        when {
            hasInput -> {
                submittedQuery = null
                queryState.clearText()
            }
            editingSearch -> focusManager.clearFocus()
            else -> onlyEnabled = false
        }
    }

    DashboardPage("功能", state = listState) {
        item(key = "feature-search") {
            Column(
                Modifier.fillMaxWidth().onFocusChanged {
                    // Refocusing the field returns to draft mode. An old results
                    // list must not reappear just because the user leaves the field.
                    if (it.hasFocus && !focused) submittedQuery = null
                    focused = it.hasFocus
                }.focusGroup()
                    .clip(RoundedCornerShape(16.dp)).background(Dashboard.card),
            ) {
                BasicTextField(
                    state = queryState,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                    textStyle = TextStyle(color = Dashboard.ink, fontSize = 14.sp, lineHeight = 20.sp),
                    cursorBrush = SolidColor(Dashboard.active),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    onKeyboardAction = { defaultAction ->
                        if (queryState.text.isBlank()) defaultAction() else submitSearch()
                    },
                    decorator = { input ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .padding(start = 13.dp, end = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DashboardIcon(WcxIcons.Search, null, Modifier.size(20.dp), tint = Dashboard.muted)
                            Spacer(Modifier.width(10.dp))
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (!hasInput) {
                                    Material3Text("搜索功能，如语音转文字", color = Dashboard.muted,
                                        fontSize = 14.sp, lineHeight = 20.sp, maxLines = 1)
                                }
                                input()
                            }
                            if (hasInput) {
                                IconButton(onClick = {
                                    focusRequester.requestFocus()
                                    submittedQuery = null
                                    queryState.clearText()
                                }) {
                                    DashboardIcon(WcxIcons.X, "清空搜索", Modifier.size(17.dp), tint = Dashboard.muted)
                                }
                            }
                            if (searching) {
                                DashboardTextButton(
                                    onClick = ::submitSearch,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Material3Text("搜索", color = Dashboard.active, fontSize = 13.sp)
                                }
                            } else if (editingSearch) {
                                DashboardTextButton(
                                    onClick = {
                                        submittedQuery = null
                                        queryState.clearText()
                                        focusManager.clearFocus()
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Material3Text("取消", color = Dashboard.active, fontSize = 13.sp)
                                }
                            }
                        }
                    },
                )
                if (showHistory) {
                    FeatureSearchHistory(
                        terms = searchHistory,
                        onChoose = { term ->
                            submittedQuery = null
                            focusRequester.requestFocus()
                            fillSearchTerm(term)
                            listState.requestScrollToItem(0)
                        },
                        onRemove = { term ->
                            focusRequester.requestFocus()
                            saveHistory(removeFeatureSearchHistoryEntry(searchHistory, term))
                        },
                        onClear = {
                            focusRequester.requestFocus()
                            saveHistory(emptyList())
                        },
                    )
                }
            }
        }

        if (showResults) {
            if (filteredItems.isEmpty()) {
                item(key = "feature-search-empty") {
                    CategoryDesignEmpty("未匹配到任何相关功能")
                }
            } else {
                item(key = "feature-search-results") {
                    CategoryDesignSection("搜索结果 · ${filteredItems.size}")
                }
                itemsIndexed(filteredItems, key = { _, item -> "search:${item.name}" }) { index, item ->
                    val choice = remember(item, searchForeground, searchRevision.intValue) {
                        val canToggle = item !is ClickableFeature || !item.noSwitchWidget
                        CategoryChoice(
                            ordinal = registeredOrdinals[item] ?: index,
                            item = item,
                            checked = if (canToggle) item.configuredEnabled else null,
                            paused = item.underArticleAdMaster && !Preferences.articleAdMasterEnabled,
                            unavailable = item.unavailableReason,
                        )
                    }
                    CategoryDesignCardItem(index, filteredItems.size) {
                        CategoryFeatureRow(
                            item.categories.firstOrNull().orEmpty(), choice, refreshSearch,
                            showStatusSummary = true,
                            togglePlainRow = true,
                        )
                    }
                }
            }
        } else if (searching) {
            item(key = "feature-search-suggestions") {
                if (suggestions.isEmpty()) {
                    CategoryDesignEmpty("暂无联想词，可按「搜索」查看结果")
                } else {
                    Spacer(Modifier.height(8.dp))
                    suggestions.forEachIndexed { index, term ->
                        CategoryDesignCardItem(index, suggestions.size) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .clickable(role = Role.Button) {
                                        fillSearchTerm(term)
                                        submitSearch()
                                    }
                                    .padding(horizontal = 13.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                DashboardIcon(WcxIcons.Search, null, Modifier.size(16.dp), tint = Dashboard.muted)
                                Spacer(Modifier.width(10.dp))
                                Material3Text(term, color = Dashboard.ink, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        } else if (!editingSearch) {
            item(key = "feature-filter") {
                DashboardSegments(listOf("分类浏览", "已启用 ${enabled.size}"), if (onlyEnabled) 1 else 0) {
                    focusManager.clearFocus()
                    onlyEnabled = it == 1
                }
            }
            if (showAprilFools) {
                item {
                    Card(
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .fillMaxWidth()
                    ) {
                        ArrowPreference(
                            title = "🏳",
                            summary = "投降喵投降喵",
                            onClick = {
                                WePrefs.putBool(AprilFools.KEY_SURRENDER, true)
                                CoroutineScope(Dispatchers.Main).launch { showToastSuspend("重启生效") }
                            },
                        )
                    }
                }
            }

            if (onlyEnabled) {
                if (enabled.isEmpty()) {
                    item {
                        Material3Text("暂无手动启用的公开功能", Modifier.padding(16.dp), color = Dashboard.muted)
                    }
                }
                itemsIndexed(enabled, key = { _, feature -> "enabled-${feature.name}" }) { index, feature ->
                    val top = if (index == 0) 20.dp else 0.dp
                    val bottom = if (index == enabled.lastIndex) 20.dp else 0.dp
                    Column(
                        Modifier.fillMaxWidth().padding(top = if (index == 0) 12.dp else 0.dp)
                            .background(Dashboard.card, RoundedCornerShape(top, top, bottom, bottom)),
                    ) {
                        EnabledDashboardRow(feature, index, onOpenFeature, onFeaturesChanged)
                    }
                }
            } else {
                FEATURE_GROUPS.forEach { (label, categories) ->
                    item(key = label) {
                        DashboardSection(label)
                        DashboardCard {
                            categories.forEachIndexed { index, (name, icon) ->
                                DashboardRow(name, icon, Tile.entries[index % 4], divider = index > 0) {
                                    onOpenCategory(name)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FeatureSearchHistory(
    terms: List<String>,
    onChoose: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    Spacer(Modifier.padding(horizontal = 13.dp).fillMaxWidth().height(1.dp).background(Dashboard.line))
    Row(
        Modifier.fillMaxWidth().padding(start = 13.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Material3Text("搜索历史", Modifier.weight(1f), color = Dashboard.muted, fontSize = 13.sp)
        DashboardTextButton(onClick = onClear) {
            Material3Text("清空全部", color = Dashboard.active, fontSize = 13.sp)
        }
    }
    Column(Modifier.heightIn(max = 192.dp).verticalScroll(rememberScrollState())) {
        terms.forEach { term ->
            Row(
                Modifier.fillMaxWidth().padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.weight(1f).heightIn(min = 48.dp)
                        .clickable { onChoose(term) }.padding(horizontal = 13.dp, vertical = 6.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Material3Text(term, color = Dashboard.ink, fontSize = 14.sp)
                }
                DashboardIconButton(modifier = Modifier.size(48.dp), onClick = { onRemove(term) }) {
                    DashboardIcon(
                        MaterialSymbols.Outlined.Delete, "删除搜索历史：$term",
                        Modifier.size(18.dp), tint = Dashboard.muted,
                    )
                }
            }
        }
    }
}

@Composable
internal fun EnabledDashboardRow(
    feature: SwitchFeature,
    index: Int,
    onOpenFeature: (String, String) -> Unit,
    onFeaturesChanged: () -> Unit,
) {
    val category = feature.categories.first()
    val activity = LocalComponentActivity.current
    val (icon, tile) = when {
        "撤回" in feature.name -> WcxIcons.ShieldCheck to Tile.Green
        "语音" in feature.name -> WcxIcons.AudioLines to Tile.Purple
        "原图" in feature.name -> WcxIcons.Image to Tile.Blue
        else -> {
            val categoryIcon = FEATURE_GROUPS.asSequence().flatMap { it.second }
                .firstOrNull { it.first == category }?.second ?: WcxIcons.LayoutGrid
            categoryIcon to Tile.entries[index % 4]
        }
    }
    DashboardRow(
        feature.name, icon, tile, divider = index != 0,
        toggle = {
            DashboardSwitch(feature.name, checked = true) { requested ->
                // Register at tap time: a prefetched pager must not overwrite a detail
                // page's pending confirmation callback. Only enabled features are listed.
                if (!requested) {
                    feature.setToggleCompletionCallback { onFeaturesChanged() }
                    if (feature.onBeforeToggle(false, activity)) feature.applyToggle(false)
                }
            }
        },
    ) { onOpenFeature(category, feature.name) }
}

// ---------------------------------------------------------------------------
//  Category detail (replaces CategorySettingsScreen)
// ---------------------------------------------------------------------------

/** 分类列表里不展示的功能（各自有独立入口）。 */
private val AI_REPLY_CHILDREN = setOf("长按智能回复", "AI 自动回复", "关键词自动回复")
internal val CATEGORY_HIDDEN_ITEMS = setOf("主题工坊", "美化首页底部导航栏") + AI_REPLY_CHILDREN

private const val FEATURE_SEARCH_HISTORY_KEY = "feature_search_history"
private const val FEATURE_SEARCH_HISTORY_LIMIT = 10

private fun updateFeatureSearchHistory(history: List<String>, query: String): List<String> {
    val term = query.trim()
    if (term.isEmpty()) return history
    return (listOf(term) + history.filterNot { it.equals(term, ignoreCase = true) })
        .take(FEATURE_SEARCH_HISTORY_LIMIT)
}

private fun removeFeatureSearchHistoryEntry(history: List<String>, term: String): List<String> {
    val index = history.indexOf(term)
    if (index < 0) return history
    return history.toMutableList().apply { removeAt(index) }
}

private fun loadFeatureSearchHistory(): List<String> = runCatching {
    val entries = JSONArray(WePrefs.getStringOrDef(FEATURE_SEARCH_HISTORY_KEY, "[]"))
    (0 until minOf(entries.length(), FEATURE_SEARCH_HISTORY_LIMIT))
        .mapNotNull { (entries.opt(it) as? String)?.trim()?.takeIf(String::isNotEmpty) }
}.getOrDefault(emptyList())

@Composable
internal fun EnabledFeaturesScreen(
    onBack: () -> Unit,
    onOpenFeature: (category: String, feature: String) -> Unit,
) {
    val features = featureStatistics().enabled
    MiuixListScaffold(
        title = "已启用功能",
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(MaterialSymbols.Outlined.Arrow_back, contentDescription = "返回")
            }
        },
    ) {
        if (features.isEmpty()) {
            item { Text("暂无手动启用的公开功能", Modifier.padding(vertical = 16.dp)) }
        }
        itemsIndexed(features, key = { _, feature -> feature.name }) { index, feature ->
            val category = feature.categories.first()
            Column(Modifier.groupedCardItem(index, features.size)) {
                ArrowPreference(
                    title = feature.displayName,
                    summary = category,
                    onClick = { onOpenFeature(category, feature.name) },
                )
            }
        }
        item { Spacer(Modifier.height(CONTENT_BOTTOM_INSET)) }
    }
}

/** Layout metadata only. New registrations fall through to a visible section. */
private class CategoryLayout(
    val subtitle: String?,
    val fallback: String,
    vararg groups: Pair<String, String>,
) {
    val sections = groups.map { (title, pattern) -> title to Regex(pattern) }
}

private val categoryLayouts by lazy {
    mapOf(
        "聊天" to CategoryLayout("语音、输入与会话工具", "会话与工具",
            "消息与输入" to "输入|语音转文字|截图|AI 助手|翻译|边写边译|@所有人",
            "语音与通话" to "语音|通话|铃声",
            "图片与文件" to "图片|原图|文件|媒体|相册|表情|贴纸|面板",
            "群聊" to "群成员|群内",
            "消息操作" to "消息|撤回|转发|引用|发送|拍一拍"),
        "联系人与群组" to CategoryLayout("联系人显示、群规则与本机统计", "群聊工具",
            "联系人" to "好友|联系人|头像|备注|添加时间|微信 ID|朋友圈|附近|跳转对话|免打扰"),
        "朋友圈" to CategoryLayout("朋友圈显示和本机导出", "显示",
            "数据与记录" to "导出|查询|批量|防撤回", "互动与发布" to "转发|上传|点赞|集赞|评论|尾巴|编辑"),
        "音视频通话" to CategoryLayout("来电界面与通话时的显示", "通话界面"),
        "通知" to CategoryLayout("声音、免打扰和通知样式", "通知规则"),
        "红包与支付" to CategoryLayout("红包设置、统计与支付相关选项", "支付与转账",
            "红包与记录" to "红包"),
        "公众号" to CategoryLayout("文章显示、网页与列表设置", "网页与列表"),
        "小程序" to CategoryLayout("小程序入口和显示", "入口与显示", "广告设置" to "广告"),
        "视频号" to CategoryLayout("媒体体验和稳定性", "显示与兼容"),
        "娱乐" to CategoryLayout("独立的小工具和趣味设置", "趣味工具"),
        "界面美化" to CategoryLayout("只调整外观，主题继续走专页", "外观设置",
            "首页与导航" to "主页|首页|主屏幕|侧边栏|「我」"),
        "个人资料" to CategoryLayout("微信资料相关设置", "资料显示"),
        "首页右上角菜单" to CategoryLayout("管理首页顶部菜单入口", "菜单项目"),
        "联系人详情页面" to CategoryLayout("联系人资料页的独立选项", "资料页显示"),
        "系统与隐私" to CategoryLayout("本机清理与系统行为", "系统行为",
            "本机工具" to "清理|扫描记录|运动|服务器|WeAgent|管理器|省电",
            "显示与交互" to "屏幕|DPI|菜单|动画|提醒|卡包|跳转"),
        "批量操作" to CategoryLayout("先选范围，再确认执行", "会话与导出",
            "联系人与标签" to "好友|标签|公众号"),
        "调试" to CategoryLayout("诊断和日志工具", "本地诊断", "崩溃与日志" to "崩溃|日志"),
        "稳定性" to CategoryLayout("兼容性与稳定性", "稳定性"),
    ) + listOf("脚本 (JS)", "脚本 (Java)", "脚本 (Python)").associateWith {
        CategoryLayout("脚本入口与运行选项", "脚本管理")
    }
}

private data class CategoryChoice(
    val ordinal: Int,
    val item: BaseFeature,
    val checked: Boolean?,
    val paused: Boolean,
    val unavailable: String?,
)

private data class CategorySection(
    val title: String,
    val choices: List<CategoryChoice>,
    val articleMaster: Boolean,
)

private fun categorySections(
    category: String,
    layout: CategoryLayout,
    items: List<BaseFeature>,
    articleEnabled: Boolean,
): List<CategorySection> {
    val groups = sortedMapOf<Int, MutableList<CategoryChoice>>()
    items.forEachIndexed { ordinal, item ->
        if (category !in item.categories || SwitchFeature.SECRET_FRIEND_CATEGORY in item.categories ||
            item.name in CATEGORY_HIDDEN_ITEMS
        ) return@forEachIndexed

        val switch = item as? SwitchFeature
        val child = category == "公众号" && switch?.underArticleAdMaster == true
        val group = if (child) -1 else layout.sections.indexOfFirst { it.second.containsMatchIn(item.name) }
            .takeIf { it >= 0 } ?: layout.sections.size
        val canToggle = switch != null && !(item is ClickableFeature && item.noSwitchWidget)
        groups.getOrPut(group) { mutableListOf() } += CategoryChoice(
            ordinal, item, if (canToggle) switch.configuredEnabled else null,
            child && !articleEnabled, item.unavailableReason,
        )
    }
    return groups.map { (group, choices) ->
        val heading = if (group == -1) "文章去广告" else layout.sections.getOrNull(group)?.first ?: layout.fallback
        CategorySection(heading, choices, articleMaster = group == -1)
    }
}

private fun filterCategory(
    sections: List<CategorySection>,
    query: String,
    onlyEnabled: Boolean,
): List<CategorySection> {
    val term = query.trim()
    if (term.isEmpty() && !onlyEnabled) return sections
    // Search replaces the tabs; clearing the text restores the selected tab and its position.
    return sections.mapNotNull { section ->
        val choices = section.choices.filter { choice ->
            val item = choice.item
            if (term.isEmpty()) choice.checked == true && !choice.paused && choice.unavailable == null
            else item.name.contains(term, ignoreCase = true) || item.description.contains(term, ignoreCase = true) ||
                (item === AiWorkbench && (AI_REPLY_CHILDREN + "AI 回复助手").any {
                    it.replace(" ", "").contains(term.replace(" ", ""), ignoreCase = true)
                })
        }
        if (choices.isEmpty()) null else section.copy(choices = choices, articleMaster = section.articleMaster && term.isEmpty())
    }
}

/** Match the LazyColumn's section headers and the optional master, not the ungrouped registry. */
private fun categoryFocusIndex(sections: List<CategorySection>, name: String?): Int {
    if (name == null) return 0
    var index = 0
    for (section in sections) {
        index += if (section.articleMaster) 2 else 1
        val match = section.choices.indexOfFirst { it.item.name == name }
        if (match >= 0) return index + match
        index += section.choices.size
    }
    return 0
}

private fun applyArticleMaster(sections: List<CategorySection>, next: Boolean) {
    val group = sections.firstOrNull { it.articleMaster } ?: return
    Preferences.articleAdMasterEnabled = next
    // Only these controllers follow the shared preference. Never rewrite saved child choices.
    group.choices.forEach { choice ->
        val feature = choice.item as? SwitchFeature ?: return@forEach
        if (feature.underArticleAdMaster) feature.isEnabled = feature.configuredEnabled
    }
}

@Composable
internal fun CategoryDetailScreen(
    categoryName: String,
    onBack: () -> Unit,
    onOpenSecretFriendDiagnostics: () -> Unit,
    focusedFeature: String? = null,
    active: Boolean = true,
) {
    // The normal secret-friend entry uses its dedicated overview. Keep the legacy, explicit
    // internal deep link separate: it must still land on the requested item, never offer search.
    if (categoryName == SwitchFeature.SECRET_FRIEND_CATEGORY) {
        FocusedSecretFriendScreen(onBack, onOpenSecretFriendDiagnostics, focusedFeature)
        return
    }
    val layout = remember(categoryName) { categoryLayouts[categoryName] ?: CategoryLayout(null, "功能设置") }
    var searchVisible by rememberSaveable(categoryName) { mutableStateOf(false) }
    var query by rememberSaveable(categoryName) { mutableStateOf("") }
    var onlyEnabled by rememberSaveable(categoryName) { mutableStateOf(false) }
    val revision = remember(categoryName) { mutableIntStateOf(0) }
    // A pending confirmation must not retain the Activity. Refresh on completion, after a
    // dialog gives back window focus, and when returning from another route in the stack.
    val refresh: () -> Unit = remember(revision) { { revision.intValue += 1 } }
    val foreground = active && LocalWindowInfo.current.isWindowFocused
    val articleEnabled = remember(categoryName, foreground, revision.intValue) {
        categoryName == "公众号" && Preferences.articleAdMasterEnabled
    }
    val sections = remember(layout, foreground, revision.intValue, articleEnabled) {
        categorySections(categoryName, layout, FeaturesProvider.ALL_HOOK_ITEMS, articleEnabled)
    }
    val hasSwitches = sections.any { section -> section.choices.any { it.checked != null } }
    val visible = remember(sections, query, onlyEnabled) { filterCategory(sections, query, onlyEnabled && hasSwitches) }
    val allState = rememberLazyListState(initialFirstVisibleItemIndex = categoryFocusIndex(sections, focusedFeature))
    val enabledState = rememberLazyListState()
    val searchState = rememberLazyListState()
    val listState = when {
        query.isNotBlank() -> searchState
        onlyEnabled && hasSwitches -> enabledState
        else -> allState
    }

    fun closeSearch() {
        query = ""
        searchVisible = false
    }

    BackHandler(enabled = active && searchVisible) { closeSearch() }
    CategoryDesignScaffold(
        title = categoryName,
        subtitle = layout.subtitle,
        onBack = { if (searchVisible) closeSearch() else onBack() },
        searchVisible = searchVisible,
        query = query,
        onSearchClick = { if (searchVisible) closeSearch() else searchVisible = true },
        onQueryChange = { next ->
            if (next != query && next.isNotBlank()) searchState.requestScrollToItem(0)
            query = next
        },
        showEnabledFilter = hasSwitches,
        onlyEnabled = onlyEnabled,
        onFilterChange = { onlyEnabled = it && hasSwitches },
        listState = listState,
    ) {
        if (visible.isEmpty()) {
            item(key = "empty") {
                CategoryDesignEmpty(when {
                    query.isNotBlank() -> "没有匹配的功能"
                    onlyEnabled -> "本分类暂无已启用的功能"
                    else -> "当前版本暂无相关设置"
                })
            }
        }
        visible.forEach { section ->
            item(key = "section:${section.title}") { CategoryDesignSection(section.title) }
            val offset = if (section.articleMaster) 1 else 0
            val count = section.choices.size + offset
            if (section.articleMaster) {
                item(key = "article-master") {
                    CategoryDesignCardItem(0, count) {
                        CategoryDesignRow(
                            title = "文章去广告总开关", summary = "仅控制文章去广告组，关闭时保留各项选择",
                            icon = WcxIcons.ShieldCheck, checked = articleEnabled,
                            onCheckedChange = { next ->
                                applyArticleMaster(sections, next)
                                refresh()
                            },
                        )
                    }
                }
            }
            itemsIndexed(section.choices, key = { _, row -> "feature:${row.ordinal}" }) { index, row ->
                CategoryDesignCardItem(index + offset, count) {
                    CategoryFeatureRow(categoryName, row, refresh)
                    row.item.Ui()
                }
            }
        }
    }
}

private fun categoryIcon(category: String, choice: CategoryChoice): Pair<ImageVector, Tile> {
    val name = choice.item.name
    return when {
        choice.item === AiWorkbench -> WcxIcons.Sparkles to Tile.Purple
        "语音" in name -> WcxIcons.AudioLines to Tile.Blue
        "图片" in name || "头像" in name || "截图" in name -> WcxIcons.Image to Tile.Purple
        "防撤回" in name || "隐藏联系人" in name -> WcxIcons.ShieldCheck to Tile.Purple
        "统计" in name || "记录" in name -> WcxIcons.ChartColumn to Tile.Orange
        "通知" in name || "提醒" in name || "免打扰" in name -> WcxIcons.Bell to Tile.Blue
        "分组" in name || "文件" in name -> WcxIcons.Folder to Tile.Green
        "群聊管理" in name -> WcxIcons.UsersRound to Tile.Green
        "网页" in name -> WcxIcons.Globe to Tile.Green
        "去除文章广告" in name -> WcxIcons.ShieldCheck to Tile.Blue
        "文章" in name -> WcxIcons.Newspaper to Tile.Purple
        "卡片" in name -> WcxIcons.NotebookText to Tile.Orange
        else -> {
            val icon = FEATURE_GROUPS.asSequence().flatMap { it.second }
                .firstOrNull { it.first == category }?.second ?: WcxIcons.LayoutGrid
            icon to Tile.entries[choice.ordinal % 4]
        }
    }
}

@Composable
private fun CategoryFeatureRow(
    category: String,
    choice: CategoryChoice,
    refresh: () -> Unit,
    showStatusSummary: Boolean = false,
    togglePlainRow: Boolean = false,
) {
    val activity = LocalComponentActivity.current
    val item = choice.item
    val feature = item as? SwitchFeature
    val reason = choice.unavailable
    val pending = reason != null && item.dexDelegates.any { it.getDescriptorString().isNullOrEmpty() }
    val (icon, tile) = categoryIcon(category, choice)
    val status = when {
        choice.paused -> if (choice.checked == true) "已保存 · 暂停" else "总开关已关闭"
        pending -> "兼容性待确认"
        reason != null -> "当前微信版本不支持"
        else -> null
    }
    val summary = when {
        choice.paused -> null
        pending -> "尚未完成兼容性检测，暂时不能开启。"
        reason != null -> reason
        else -> item.description.takeIf { it.isNotBlank() }
    }
    val statusSummary = if (showStatusSummary && reason != null && choice.checked == true && !choice.paused) {
        listOfNotNull(summary, "可手动关闭已保存的开关。").joinToString(" ")
    } else summary
    CategoryDesignRow(
        title = item.name,
        summary = statusSummary,
        icon = icon,
        tile = tile,
        status = status,
        showStatusSummary = showStatusSummary,
        toggleRow = togglePlainRow && item !is ClickableFeature && reason == null && !choice.paused,
        checked = choice.checked,
        switchEnabled = !choice.paused && (reason == null || choice.checked == true),
        onCheckedChange = if (feature == null || choice.checked == null || choice.paused) null else { next ->
            // A confirmation may call applyToggle later. Prefetching must not steal the callback.
            val unavailable = if (next) feature.unavailableReason else null
            if (unavailable != null) {
                showToast(unavailable)
            } else if (!feature.underArticleAdMaster || Preferences.articleAdMasterEnabled) {
                feature.setToggleCompletionCallback { refresh() }
                if (feature.onBeforeToggle(next, activity)) feature.applyToggle(next)
            }
        },
        onOpen = if (item !is ClickableFeature || reason != null || choice.paused) null else {
            {
                if (choice.checked != null) item.setToggleCompletionCallback { refresh() }
                runCatching { item.onClick(activity) }.onFailure {
                    WeLogger.e("SettingsActivity", "onClick failed for ${item.displayName}", it)
                    showToast("暂时无法打开此项设置")
                }
            }
        },
    )
}

@Composable
private fun FocusedSecretFriendScreen(
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    focusedFeature: String?,
) {
    val items = remember {
        FeaturesProvider.ALL_HOOK_ITEMS.filter {
            SwitchFeature.SECRET_FRIEND_CATEGORY in it.categories && it.name !in CATEGORY_HIDDEN_ITEMS
        }
    }
    val switchStates = remember { mutableStateMapOf<BaseFeature, Boolean>() }
    var masterEnabled by remember { mutableStateOf(Preferences.secretFriendMasterEnabled) }
    val focusedIndex = items.indexOfFirst { it.name == focusedFeature }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = if (focusedIndex < 0) 0 else focusedIndex + 2)
    MiuixListScaffold(
        title = SwitchFeature.SECRET_FRIEND_CATEGORY,
        listState = listState,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(MaterialSymbols.Outlined.Arrow_back, contentDescription = "返回")
            }
        },
    ) {
        item {
            Column(Modifier.padding(top = 12.dp).groupedCardItem(0, 1)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("密友功能总开关", fontWeight = FontWeight.Medium,
                            fontSize = MiuixTheme.textStyles.headline1.fontSize)
                        Text("关闭后本分类下所有功能都不生效（各开关状态保留）",
                            fontSize = MiuixTheme.textStyles.body2.fontSize, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                    Switch(checked = masterEnabled, onCheckedChange = { next ->
                        masterEnabled = next
                        Preferences.secretFriendMasterEnabled = next
                        items.filterIsInstance<SwitchFeature>().forEach { feature ->
                            feature.isEnabled = if (feature === SecretFriendManager) next
                            else next && WePrefs.getBoolOrFalse(feature.name)
                        }
                        switchStates.clear()
                    })
                }
            }
        }
        item {
            Card(Modifier.padding(top = 8.dp).fillMaxWidth()) {
                ArrowPreference(title = "密友功能诊断", startAction = {}, onClick = onOpenDiagnostics)
            }
        }
        itemsIndexed(items, key = { index, _ -> "secret:$index" }) { index, item ->
            Column(Modifier.groupedCardItem(index, items.size)) {
                FeatureRow(
                    item = item,
                    checked = switchStates[item] ?: (item as? SwitchFeature)?.configuredEnabled ?: false,
                    groupPaused = !masterEnabled && item is SwitchFeature && !(item is ClickableFeature && item.noSwitchWidget),
                    allowPausedClick = true,
                    onCheckedChange = { switchStates[item] = it },
                )
                item.Ui()
            }
        }
        item { Spacer(Modifier.height(CONTENT_BOTTOM_INSET)) }
    }
}
