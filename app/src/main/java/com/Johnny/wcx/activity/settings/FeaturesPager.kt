package com.Johnny.wcx.activity.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon as DashboardIcon
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.*
import androidx.compose.foundation.layout.Box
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
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.ui.content.TextButton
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

    // 设置页搜索**显式排除密友功能**：避免输入任意关键词（如"隐藏"）就把密友功能暴露出来。
    // 密友入口 = 设置分类列表最后一项；分类详情页仍按 categories 正常显示全部密友开关。
    val searchableItems = remember {
        FeaturesProvider.ALL_HOOK_ITEMS
            .filterIsInstance<SwitchFeature>()
            .filter { item -> "密友功能" !in item.categories }
    }
    val filteredItems = remember(query) {
        if (!searching) emptyList()
        else searchableItems.filter {
            it.name.contains(query, ignoreCase = true) ||
                    it.description.contains(query, ignoreCase = true) ||
                    (it === AiWorkbench && "AI回复助手".contains(query.replace(" ", ""), ignoreCase = true))
        }.map { if (it.name in AI_REPLY_CHILDREN) AiWorkbench else it }.distinctBy { it.name }
    }
    val switchStates = remember(visible) { mutableStateMapOf<String, Boolean>() }
    var searchHistory by remember { mutableStateOf(loadFeatureSearchHistory()) }

    fun saveHistory(next: List<String>) {
        if (next == searchHistory) return
        if (next.isEmpty()) WePrefs.remove(FEATURE_SEARCH_HISTORY_KEY)
        else WePrefs.putString(FEATURE_SEARCH_HISTORY_KEY, JSONArray(next).toString())
        searchHistory = next
    }

    // A back press while searching clears the query first (after the IME's own
    // back has dismissed the keyboard) rather than exiting the module settings.
    BackHandler(enabled = visible && (hasInput || onlyEnabled)) {
        if (hasInput) queryState.clearText() else onlyEnabled = false
    }

    DashboardPage("功能", state = listState) {
        item(key = "feature-search") {
            BasicTextField(
                state = queryState,
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester)
                    .onFocusChanged { focused = it.hasFocus },
                textStyle = TextStyle(color = Dashboard.ink, fontSize = 14.sp, lineHeight = 20.sp),
                cursorBrush = SolidColor(Dashboard.active),
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { defaultAction ->
                    if (filteredItems.isNotEmpty()) {
                        saveHistory(updateFeatureSearchHistory(searchHistory, query))
                    }
                    defaultAction()
                },
                decorator = { input ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .background(Dashboard.card, RoundedCornerShape(16.dp)).padding(start = 13.dp, end = 10.dp),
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
                            IconButton(onClick = { queryState.clearText() }) {
                                DashboardIcon(WcxIcons.X, "清空搜索", Modifier.size(17.dp), tint = Dashboard.muted)
                            }
                        }
                    }
                },
            )
        }

        if (searching) {
            // Search results replace the category list while a query is active
            if (filteredItems.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "未匹配到任何相关功能",
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            } else {
                itemsIndexed(filteredItems, key = { _, item -> item.name }) { index, item ->
                    Column(
                        modifier = Modifier
                            .then(if (index == 0) Modifier.padding(top = 12.dp) else Modifier)
                            .groupedCardItem(index, filteredItems.size),
                    ) {
                        FeatureRow(
                            item = item,
                            checked = switchStates[item.name] ?: item.configuredEnabled,
                            onCheckedChange = {
                                switchStates[item.name] = it
                                onFeaturesChanged()
                            },
                        )
                    }
                }
            }
        } else {
            item(key = "feature-filter") {
                DashboardSegments(listOf("分类浏览", "已启用 ${enabled.size}"), if (onlyEnabled) 1 else 0) {
                    focusManager.clearFocus()
                    onlyEnabled = it == 1
                }
            }
            if (focused && searchHistory.isNotEmpty()) {
                item {
                    Card(Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("搜索历史", Modifier.weight(1f))
                            TextButton(onClick = { saveHistory(emptyList()) }) { Material3Text("清空全部") }
                        }
                        searchHistory.forEach { term ->
                            Row(
                                Modifier.fillMaxWidth().padding(end = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.weight(1f).heightIn(min = 48.dp)
                                        .clickable {
                                            queryState.edit {
                                                replace(0, length, term)
                                                selection = TextRange(length)
                                            }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(term)
                                }
                                IconButton(
                                    modifier = Modifier.size(48.dp),
                                    onClick = { saveHistory(removeFeatureSearchHistoryEntry(searchHistory, term)) },
                                ) {
                                    DashboardIcon(
                                        MaterialSymbols.Outlined.Delete, "删除搜索历史：$term",
                                        Modifier.size(18.dp), tint = Dashboard.muted,
                                    )
                                }
                            }
                        }
                    }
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

@Composable
fun CategoryDetailScreen(
    categoryName: String,
    onBack: () -> Unit,
    onOpenSecretFriendDiagnostics: () -> Unit,
    focusedFeature: String? = null,
) {
    val items = remember(categoryName) {
        FeaturesProvider.ALL_HOOK_ITEMS
            .filter { categoryName in it.categories }
            // 这两个已各自有独立入口（主题工坊在「微信主题」卡、底栏美化并入主题页），
            // 不再在「界面美化」分类里重复出现。
            .filterNot { it.name in CATEGORY_HIDDEN_ITEMS }
    }
    val switchStates = remember(categoryName) {
        mutableStateMapOf<String, Boolean>().apply {
            items.forEach { put(it.name, (it as? SwitchFeature)?.configuredEnabled ?: false) }
        }
    }

    val isSecretFriendCategory = categoryName == SwitchFeature.SECRET_FRIEND_CATEGORY
    // 「文章去广告」总开关组住在「公众号」分类里：只管辖组内两个功能，分类里其他功能不受影响。
    val hasArticleAdMaster = items.any { (it as? SwitchFeature)?.underArticleAdMaster == true }
    var masterEnabled by remember(categoryName) {
        mutableStateOf(
            if (isSecretFriendCategory) Preferences.secretFriendMasterEnabled
            else Preferences.articleAdMasterEnabled
        )
    }

    // 受总开关控制的项目紧跟总开关，关闭时仍可看到已保存的选择。
    val visibleItems = if (hasArticleAdMaster) {
        items.sortedByDescending { (it as? SwitchFeature)?.underArticleAdMaster == true }
    } else items

    // 总开关行与列表合成一张卡（仅文章去广告组）：总开关占第 0 行，列表行顺延；
    // 密友分类中间隔着诊断卡，保持各自成卡。
    val mergeMasterIntoList = hasArticleAdMaster && !isSecretFriendCategory
    val groupItemCount = visibleItems.size + if (mergeMasterIntoList) 1 else 0
    val focusedIndex = visibleItems.indexOfFirst { it.name == focusedFeature }
    val leadingRows = if (isSecretFriendCategory) 2 else if (hasArticleAdMaster) 1 else 0
    val firstRow = if (focusedIndex >= 0) focusedIndex + leadingRows else 0
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = firstRow)

    // 总开关：切换后立即对该分类下所有开关生效（各功能自身开关状态保留）。
    fun applyMasterSwitch(next: Boolean) {
        masterEnabled = next
        if (isSecretFriendCategory) {
            Preferences.secretFriendMasterEnabled = next
            items.filterIsInstance<SwitchFeature>().forEach { feature ->
                // 「密友名单管理」是密友名单编辑入口（无独立开关），直接跟随总开关；
                // 其余功能按各自原有开关状态恢复。
                feature.isEnabled = if (feature.name == SecretFriendManager.name) {
                    next
                } else {
                    next && WePrefs.getBoolOrFalse(feature.name)
                }
            }
            switchStates.keys.forEach { key ->
                switchStates[key] = next && WePrefs.getBoolOrFalse(key)
            }
        } else {
            // 「文章去广告」组：只动组内两个子功能，分类里其他功能不受影响。
            Preferences.articleAdMasterEnabled = next
            items.filterIsInstance<SwitchFeature>().filter { it.underArticleAdMaster }.forEach { feature ->
                // The master gates effects; controllers and saved child choices remain.
                feature.isEnabled = feature.configuredEnabled
                switchStates[feature.name] = feature.configuredEnabled
            }
        }
    }

    MiuixListScaffold(
        title = categoryName,
        listState = listState,
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = MaterialSymbols.Outlined.Arrow_back,
                    contentDescription = "返回",
                    tint = MiuixTheme.colorScheme.onBackground,
                )
            }
        },
    ) {
        if (items.isEmpty()) return@MiuixListScaffold

        if (isSecretFriendCategory || hasArticleAdMaster) {
            item {
                Column(
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .groupedCardItem(0, if (mergeMasterIntoList) groupItemCount else 1),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = if (isSecretFriendCategory) "密友功能总开关" else "文章去广告总开关",
                                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                                    fontWeight = FontWeight.Medium,
                                    color = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                            Text(
                                text = if (isSecretFriendCategory) {
                                    "关闭后本分类下所有功能都不生效（各开关状态保留）"
                                } else {
                                    "仅控制下方两项，暂停时保留各自的选择"
                                },
                                fontSize = MiuixTheme.textStyles.body2.fontSize,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                        Switch(checked = masterEnabled, onCheckedChange = ::applyMasterSwitch)
                    }
                }
            }
        }

        if (isSecretFriendCategory) {
            item {
                Card(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth(),
                ) {
                    ArrowPreference(
                        title = "密友功能诊断",
                        startAction = {},
                        onClick = { onOpenSecretFriendDiagnostics() },
                    )
                }
            }
        }

        itemsIndexed(visibleItems, key = { _, item -> item.name }) { index, item ->
            Column(
                modifier = Modifier
                    .then(if (index == 0 && !mergeMasterIntoList) Modifier.padding(top = 12.dp) else Modifier)
                    .groupedCardItem(index + if (mergeMasterIntoList) 1 else 0, groupItemCount),
            ) {
                FeatureRow(
                    item = item,
                    checked = switchStates[item.name] ?: false,
                    groupPaused = (item as? SwitchFeature)?.underArticleAdMaster == true && !masterEnabled,
                    onCheckedChange = { switchStates[item.name] = it },
                )
                item.Ui()
            }
        }

        item { Spacer(Modifier.height(CONTENT_BOTTOM_INSET)) }
    }
}

