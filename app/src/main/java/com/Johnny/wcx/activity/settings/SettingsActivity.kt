package com.Johnny.wcx.activity.settings

import android.os.Bundle
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.platform.LocalView
import com.Johnny.wcx.ui.content.FloatingBottomBar
import com.Johnny.wcx.ui.content.FloatingBottomBarDefaults
import com.Johnny.wcx.ui.content.FloatingBottomBarItem
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.Johnny.wcx.ui.dashboard.*
import com.Johnny.wcx.ui.utils.theme.ThemeSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.Keep
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text as DashboardText
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Settings
import com.Johnny.wcx.features.core.BaseFeature
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.ui.content.MiuixStackNavigator
import com.Johnny.wcx.ui.content.liquid.vibrancy
import com.Johnny.wcx.ui.utils.CommonContextWrapper
import com.Johnny.wcx.ui.utils.theme.ModuleTheme
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToast
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.ui.draw.clipToBounds

val LocalComponentActivity = staticCompositionLocalOf<ComponentActivity> { error("not provided") }

@Keep
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val context = CommonContextWrapper(this)
        val resources = context.resources

        setContent {
            CompositionLocalProvider(
                LocalContext provides context,
                LocalResources provides resources,
                LocalActivity provides this,
                LocalComponentActivity provides this
            ) {
                ModuleTheme {
                    SettingsRoot(onFinish = { finish() })
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
//  Feature categories (name -> icon)
// ---------------------------------------------------------------------------

// 「密友功能」分类刻意放在列表**最后**（隐蔽入口，不显眼）。
// 设置页搜索会显式排除该分类（见 FeaturesPager），避免随便搜一个词就把密友功能暴露出来。
internal val FEATURE_GROUPS = listOf(
    "沟通与消息" to listOf(
        "聊天" to WcxIcons.MessagesSquare,
        "联系人与群组" to WcxIcons.UsersRound,
        "朋友圈" to WcxIcons.Aperture,
        "音视频通话" to WcxIcons.Phone,
        "通知" to WcxIcons.Bell,
    ),
    "内容与服务" to listOf(
        "红包与支付" to WcxIcons.Wallet,
        "公众号" to WcxIcons.Newspaper,
        "小程序" to WcxIcons.Blocks,
        "视频号" to WcxIcons.Clapperboard,
        "娱乐" to WcxIcons.Gamepad2,
    ),
    "外观与个人" to listOf(
        "界面美化" to WcxIcons.Palette,
        "个人资料" to WcxIcons.UserRound,
        "首页右上角菜单" to WcxIcons.CirclePlus,
        "联系人详情页面" to WcxIcons.Contact,
    ),
    "系统与工具" to listOf(
        "系统与隐私" to WcxIcons.ShieldCheck,
        "批量操作" to WcxIcons.ListChecks,
        "脚本 (JS)" to WcxIcons.Braces,
        "脚本 (Java)" to WcxIcons.FileCode,
        "调试" to WcxIcons.Bug,
        "密友功能" to WcxIcons.UsersRound,
    ),
)

// ---------------------------------------------------------------------------
//  Root: shared five-tab pager with an optional single-page dashboard
// ---------------------------------------------------------------------------

/** Navigation targets for the Settings activity's stack. */
internal sealed interface SettingsNavTarget {
    data class Section(val section: SettingsSection) : SettingsNavTarget
    data object Main : SettingsNavTarget
    data class Category(val name: String, val feature: String? = null) : SettingsNavTarget
    data object EnabledFeatures : SettingsNavTarget
    data object License : SettingsNavTarget
    data object Acknowledgements : SettingsNavTarget
    data object ScriptMarket : SettingsNavTarget
    data object ScriptManager : SettingsNavTarget
    data object ScriptDiagnostics : SettingsNavTarget
    data object ScriptFaq : SettingsNavTarget
    data class SecretFriendGroup(val section: SecretFriendSection) : SettingsNavTarget
    data object SecretFriendDiagnostics : SettingsNavTarget
    data object ModuleHealth : SettingsNavTarget
    data object ThemeWorkshop : SettingsNavTarget
}

/**
 * 功能对象（在 Compose 之外）点击后要进子页面时的投递口。
 * 例如「界面美化 → 主题」：ThemeStore.onClick 只能拿到 Activity，拿不到导航栈。
 */
internal object SettingsNavigation {
    val pending = mutableStateOf<SettingsNavTarget?>(null)

    fun requestThemeWorkshop() {
        pending.value = SettingsNavTarget.ThemeWorkshop
    }
}

@Composable
private fun SettingsRoot(onFinish: () -> Unit) {
    val stack = remember { mutableStateListOf<SettingsNavTarget>(SettingsNavTarget.Main) }

    // 接住功能对象的导航请求，避免「点了主题只弹对话框」这种割裂体验。
    val navRequest = SettingsNavigation.pending.value
    LaunchedEffect(navRequest) {
        if (navRequest != null) {
            stack.add(navRequest)
            SettingsNavigation.pending.value = null
        }
    }

    val mainActive = stack.lastOrNull() == SettingsNavTarget.Main
    // The pager remains composed behind secondary pages. Reread settings on return;
    // changing layout starts at its own home rather than stranding the user in Settings.
    var layout by remember(mainActive) { mutableStateOf(DashboardLayout.read()) }
    MiuixStackNavigator(stack = stack, onExitRoot = onFinish) { screen, push, pop ->
        when (screen) {
            SettingsNavTarget.Main -> key(layout.singlePage) {
                MainPagerScreen(
                    active = mainActive,
                    layout = layout,
                    onSwitchLayout = {
                        val singlePage = !layout.singlePage
                        WePrefs.putBool(DashboardLayout.SINGLE, singlePage)
                        layout = layout.copy(singlePage = singlePage)
                    },
                    onOpenCategory = { push(SettingsNavTarget.Category(it)) },
                    onOpenFeature = { category, feature -> push(SettingsNavTarget.Category(category, feature)) },
                    onOpenSection = { push(SettingsNavTarget.Section(it)) },
                    onOpenEnabledFeatures = { push(SettingsNavTarget.EnabledFeatures) },
                    onOpenScriptMarket = { push(SettingsNavTarget.ScriptMarket) },
                    onOpenScriptManager = { push(SettingsNavTarget.ScriptManager) },
                    onOpenScriptDiagnostics = { push(SettingsNavTarget.ScriptDiagnostics) },
                    onOpenScriptFaq = { push(SettingsNavTarget.ScriptFaq) },
                    onOpenModuleHealth = { push(SettingsNavTarget.ModuleHealth) },
                )
            }

            is SettingsNavTarget.Section -> SettingsDetailScreen(
                section = screen.section,
                onBack = pop,
                onOpenLicense = { push(SettingsNavTarget.License) },
                onOpenAcknowledgements = { push(SettingsNavTarget.Acknowledgements) },
            )

            is SettingsNavTarget.Category -> if (
                screen.name == SwitchFeature.SECRET_FRIEND_CATEGORY && screen.feature == null
            ) {
                CompositionLocalProvider(LocalDashboardCustomColors provides ThemeSettings.customColor) {
                    SecretFriendOverviewRoute(
                        active = stack.lastOrNull() == screen,
                        onBack = pop,
                        onOpenGroup = { push(SettingsNavTarget.SecretFriendGroup(it)) },
                        onOpenDiagnostics = { push(SettingsNavTarget.SecretFriendDiagnostics) },
                    )
                }
            } else {
                CompositionLocalProvider(LocalDashboardCustomColors provides ThemeSettings.customColor) {
                    CategoryDetailScreen(
                        categoryName = screen.name,
                        focusedFeature = screen.feature,
                        active = stack.lastOrNull() == screen,
                        onBack = pop,
                        onOpenSecretFriendDiagnostics = { push(SettingsNavTarget.SecretFriendDiagnostics) },
                    )
                }
            }

            is SettingsNavTarget.SecretFriendGroup -> {
                CompositionLocalProvider(LocalDashboardCustomColors provides ThemeSettings.customColor) {
                    SecretFriendSectionRoute(section = screen.section, onBack = pop)
                }
            }

            SettingsNavTarget.EnabledFeatures -> EnabledFeaturesScreen(
                onBack = pop,
                onOpenFeature = { category, feature -> push(SettingsNavTarget.Category(category, feature)) },
            )

            SettingsNavTarget.License -> LicenseScreen(
                onBack = pop,
            )

            SettingsNavTarget.Acknowledgements -> AcknowledgementsScreen(
                onBack = pop,
            )

            SettingsNavTarget.ScriptMarket -> ScriptMarketScreen(onBack = pop)

            SettingsNavTarget.ScriptManager -> ScriptManagerScreen(onBack = pop)

            SettingsNavTarget.ScriptDiagnostics -> ScriptDiagnosticsScreen(onBack = pop)

            SettingsNavTarget.ScriptFaq -> ScriptFaqScreen(onBack = pop)

            SettingsNavTarget.ThemeWorkshop -> ThemeWorkshopScreen(onBack = pop)

            SettingsNavTarget.SecretFriendDiagnostics -> SecretFriendDiagnosticsScreen(onBack = pop)

            SettingsNavTarget.ModuleHealth -> ModuleHealthScreen(onBack = pop)
        }
    }
}

@Composable
private fun MainPagerScreen(
    active: Boolean,
    layout: DashboardLayout,
    onSwitchLayout: () -> Unit,
    onOpenCategory: (String) -> Unit,
    onOpenEnabledFeatures: () -> Unit,
    onOpenFeature: (String, String) -> Unit,
    onOpenSection: (SettingsSection) -> Unit,
    onOpenScriptMarket: () -> Unit,
    onOpenScriptManager: () -> Unit,
    onOpenScriptDiagnostics: () -> Unit,
    onOpenScriptFaq: () -> Unit,
    onOpenModuleHealth: () -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { TAB_ITEMS.size })
    val featureList = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val query = rememberTextFieldState()
    var focusSearch by remember { mutableStateOf(false) }
    var enabledRevision by remember { mutableIntStateOf(0) }
    // Category details stay on the navigation stack while the pager is mounted.
    // Snapshot the real switches again after a detail edit or a horizontal swipe.
    val stats = remember(active, pagerState.settledPage, enabledRevision) { featureStatistics() }
    val search: () -> Unit = {
        scope.launch {
            query.clearText()
            pagerState.animateScrollToPage(1)
            featureList.scrollToItem(0)
            focusSearch = true
        }
    }

    val isDragged by pagerState.interactionSource.collectIsDraggedAsState()
    val backdrop = rememberLayerBackdrop()
    // Android 12 adds hardware blur; the existing lens/highlight gate shaders on API 33.
    val glass = !layout.singlePage && layout.glass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        LocalView.current.isHardwareAccelerated
    val barSpace = when {
        layout.singlePage -> 0.dp
        layout.floating -> 76.dp
        else -> 66.dp
    }
    val select: (Int) -> Unit = { index ->
        haptic.performHapticFeedback(HapticFeedbackType.ContextClick)
        scope.launch { pagerState.animateScrollToPage(index) }
    }
    val home: () -> Unit = {
        focusSearch = false
        query.clearText()
        scope.launch { pagerState.scrollToPage(0) }
    }
    BackHandler(enabled = layout.singlePage && active && pagerState.settledPage != 0, onBack = home)
    CompositionLocalProvider(
        LocalDashboardCustomColors provides ThemeSettings.customColor,
        LocalDashboardBarSpace provides barSpace,
    ) {
        Box(
            Modifier.fillMaxSize().background(Dashboard.canvas)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding(),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = !layout.singlePage,
                modifier = Modifier.fillMaxSize().then(if (glass) Modifier.layerBackdrop(backdrop) else Modifier),
                key = { it },
            ) { page ->
                CompositionLocalProvider(LocalDashboardBack provides if (layout.singlePage && page != 0) home else null) {
                    when (page) {
                        0 -> if (layout.singlePage) {
                            SinglePageHome(
                                stats = stats,
                                onSearch = search,
                                onSwitchLayout = onSwitchLayout,
                                onOpenCategory = onOpenCategory,
                                onOpenSection = onOpenSection,
                                onOpenEnabledFeatures = onOpenEnabledFeatures,
                                onOpenModuleHealth = onOpenModuleHealth,
                                onOpenTab = { index -> scope.launch { pagerState.scrollToPage(index) } },
                            )
                        } else HomePager(
                            onOpenFeatures = search,
                            onSwitchLayout = onSwitchLayout,
                            onOpenFeature = onOpenFeature,
                            onOpenSection = onOpenSection,
                            onOpenEnabledFeatures = onOpenEnabledFeatures,
                            onOpenModuleHealth = onOpenModuleHealth,
                            stats = stats,
                            onFeaturesChanged = { enabledRevision++ },
                        )
                        1 -> FeaturesPager(
                            onOpenCategory = onOpenCategory,
                            onOpenFeature = onOpenFeature,
                            listState = featureList,
                            queryState = query,
                            focusSearch = focusSearch,
                            onFocused = { focusSearch = false },
                            visible = active && pagerState.settledPage == 1,
                            stats = stats,
                            onFeaturesChanged = { enabledRevision++ },
                        )
                        2 -> ScriptsPager(
                            onOpenMarket = onOpenScriptMarket,
                            onOpenManager = onOpenScriptManager,
                            onOpenDiagnostics = onOpenScriptDiagnostics,
                            onOpenFaq = onOpenScriptFaq,
                            onOpenCategory = onOpenCategory,
                            onSearch = search,
                        )
                        // The log viewer has a fixed action row outside its lazy list.
                        3 -> Box(Modifier.fillMaxSize().padding(bottom = barSpace)) {
                            LogsPager(visible = active && pagerState.settledPage == 3)
                        }
                        else -> SettingsPager(onOpenSection, onOpenModuleHealth, search)
                    }
                }
            }
            if (layout.singlePage) return@Box
            if (layout.floating) {
                FloatingBottomBar(
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                        .widthIn(max = 480.dp).fillMaxWidth().selectableGroup(),
                    selectedIndex = { pagerState.targetPage },
                    progress = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
                    isTracking = { isDragged },
                    onSelected = select,
                    backdrop = backdrop,
                    tabsCount = TAB_ITEMS.size,
                    isBlurEnabled = glass,
                    glassTintAlpha = if (Dashboard.dark) 0.86f else 0.94f,
                    glassIndicatorTint = Dashboard.active.copy(alpha = 0.14f),
                    darkTheme = Dashboard.dark,
                    colors = FloatingBottomBarDefaults.colors(
                        containerColor = Dashboard.card,
                        indicatorColor = Dashboard.active,
                        contentColor = Dashboard.muted,
                        activeContentColor = Dashboard.active,
                    ),
                ) {
                    TAB_ITEMS.forEachIndexed { index, (label, icon) ->
                        val current = pagerState.targetPage == index
                        FloatingBottomBarItem(
                            modifier = Modifier.semantics { selected = current },
                            onClick = { select(index) },
                        ) {
                            androidx.compose.material3.Icon(icon, null, Modifier.size(21.dp))
                            DashboardText(label, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
                                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal)
                        }
                    }
                }
            } else {
                val bar = Modifier.align(Alignment.BottomCenter)
                val tint = Dashboard.card.copy(alpha = .7f)
                DashboardNav(
                    tabs = TAB_ITEMS,
                    selected = pagerState.targetPage,
                    modifier = if (glass) bar.drawBackdrop(
                        backdrop = backdrop,
                        shape = { RectangleShape },
                        effects = {
                            vibrancy()
                            blur(12.dp.toPx(), 12.dp.toPx())
                        },
                        onDrawSurface = { drawRect(tint) },
                    ) else bar.background(Dashboard.card),
                    onSelect = select,
                )
            }
        }
    }
}

private val TAB_ITEMS = listOf(
    "主页" to WcxIcons.House,
    "功能" to WcxIcons.LayoutGrid,
    "脚本" to WcxIcons.SquareTerminal,
    "日志" to WcxIcons.ScrollText,
    "设置" to WcxIcons.Settings,
)

/** Secondary screens still use the original inset-aware scaffold. */
val CONTENT_BOTTOM_INSET = 88.dp

// ---------------------------------------------------------------------------
//  Shared scaffold: miuix Scaffold + collapsing TopAppBar + scrollable column
// ---------------------------------------------------------------------------

@Composable
fun MiuixListScaffold(
    title: String,
    navigationIcon: @Composable (() -> Unit)? = null,
    // 关闭后顶栏使用不透明底色、列表不再注册为模糊源，用于规避特定页面（内容为单个超高 item）
    // 在滚动时 backdrop 采样越界导致的顶部灰块。
    blurTopBar: Boolean = true,
    // 内容左右内边距。脚本 Tab 内嵌 Hchat 内容（其 SettingsCard 自带 12dp），此处传 0 避免双重内边距。
    horizontalPadding: Dp = 12.dp,
    subtitle: String = "",
    actions: @Composable () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior()
    // The LazyColumn is registered as the blur source; the top bar samples that captured
    // layer through drawBackdrop and paints itself transparent, so scrolled content shows
    // through blurred behind the collapsed bar (InstallerX's useBlur pattern, on miuix-blur glass).
    val barBackdrop = rememberLayerBackdrop()
    val barTint = MiuixTheme.colorScheme.surface.copy(alpha = 0.67f)
    Scaffold(
        topBar = {
            TopAppBar(
                modifier = if (blurTopBar) {
                    Modifier.drawBackdrop(
                        backdrop = barBackdrop,
                        shape = { RectangleShape },
                        effects = {
                            vibrancy()
                            blur(24.dp.toPx(), 24.dp.toPx())
                        },
                        onDrawSurface = { drawRect(barTint) },
                    )
                } else {
                    Modifier
                },
                // Transparent so the miuix bar's own opaque surface doesn't hide the blur.
                color = if (blurTopBar) Color.Transparent else MiuixTheme.colorScheme.surface,
                title = title,
                subtitle = subtitle,
                scrollBehavior = scrollBehavior,
                navigationIcon = { navigationIcon?.invoke() },
                actions = { actions() },
            )
        },
        popupHost = {},
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxHeight()
                // 修复「列表页顶部出现异常灰块」：内容超出/回弹时 backdrop 采样会越界绘制。
                .then(if (blurTopBar) Modifier.clipToBounds().layerBackdrop(barBackdrop) else Modifier)
                .scrollEndHaptic()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .padding(horizontal = horizontalPadding),
            contentPadding = innerPadding,
            overscrollEffect = null,
            content = content,
        )
    }
}

// ---------------------------------------------------------------------------
//  Grouped card: emit each row as its own LazyColumn item so the list stays
//  virtualized, while the per-corner squircle background makes the rows read as
//  one continuous card (round top on the first row, round bottom on the last).
// ---------------------------------------------------------------------------

/**
 * Squircle background matching [Card]'s look but applied per-row, so a long feature list can be
 * emitted as individual `item {}`s (virtualized) instead of one giant `item { Card { forEach } }`
 * that composes every row at once. [index]/[count] pick which corners are rounded.
 */
@Composable
fun Modifier.groupedCardItem(index: Int, count: Int): Modifier {
    val r = CardDefaults.CornerRadius
    val z = 0.dp
    val top = index == 0
    val bottom = index == count - 1
    return fillMaxWidth()
        .squircleSurface(
            color = MiuixTheme.colorScheme.surfaceContainer,
            topStart = if (top) r else z,
            topEnd = if (top) r else z,
            bottomEnd = if (bottom) r else z,
            bottomStart = if (bottom) r else z,
        )
}

// ---------------------------------------------------------------------------
//  Shared feature row (miuix) — used by category detail and search
// ---------------------------------------------------------------------------

@Composable
fun FeatureRow(
    item: BaseFeature,
    checked: Boolean,
    groupPaused: Boolean = (item as? SwitchFeature)?.underArticleAdMaster == true && !com.Johnny.wcx.constants.Preferences.articleAdMasterEnabled,
    allowPausedClick: Boolean = false,
    onCheckedChange: (Boolean) -> Unit,
) {
    val context = LocalComponentActivity.current
    val configKey = item.name

    fun openClickable(feature: ClickableFeature) {
        runCatching { feature.onClick(context) }
            .onFailure { WeLogger.e("SettingsActivity", "onClick failed for ${feature.displayName}", it) }
    }

    // API 服务 / 常驻常开功能等无开关项（非 SwitchFeature）：仅展示信息行，不注册开关
    if (item !is SwitchFeature) {
        BasicComponent(onClick = null) {
            Text(
                text = item.displayName,
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = BasicComponentDefaults.titleColor().color,
            )
            Text(
                text = item.description,
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = BasicComponentDefaults.summaryColor().color,
            )
        }
        return
    }

    if (groupPaused) {
        BasicComponent(
            title = item.displayName,
            summary = if (checked) "总开关已关闭，保留开启选择" else "总开关已关闭",
            onClick = if (allowPausedClick && item is ClickableFeature) ({ openClickable(item) }) else null,
            endActions = { androidx.compose.material3.Switch(checked, onCheckedChange = null, enabled = false) },
        )
        return
    }

    DisposableEffect(configKey) {
        item.setToggleCompletionCallback { onCheckedChange(item.isEnabled) }
        onDispose {}
    }

    fun toggle(requested: Boolean) {
        item as SwitchFeature
        // 当前微信版本已不支持该功能时直接拒绝开启并说明原因，而不是让用户开了发现没反应。
        val unavailable = if (requested) item.unavailableReason else null
        if (unavailable != null) {
            WeLogger.w("SettingsActivity", "拒绝开启 ${item.displayName}：$unavailable")
            showToast(unavailable)
            return
        }
        if (item.onBeforeToggle(requested, context)) {
            WePrefs.putBool(configKey, requested)
            item.isEnabled = requested
            onCheckedChange(requested)
        }
    }

    val unavailable = item.unavailableReason
    if (unavailable != null) {
        UnavailableFeatureRow(item, unavailable, checked, onDisable = { toggle(false) })
        return
    }

    when (item) {
        is ClickableFeature -> BasicComponent(
            onClick = { openClickable(item) },
            endActions = {
                if (!item.noSwitchWidget) {
                    Switch(checked = checked, onCheckedChange = { toggle(it) })
                }
            },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.name,
                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                    fontWeight = FontWeight.Medium,
                    color = BasicComponentDefaults.titleColor().color,
                )
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = MaterialSymbols.Outlined.Settings,
                    contentDescription = "可配置",
                    modifier = Modifier
                        .padding(end = if (!item.noSwitchWidget) 8.dp else 0.dp)
                        .size(20.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                text = item.description,
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = BasicComponentDefaults.summaryColor().color,
            )
        }

        is SwitchFeature -> SwitchPreference(
            title = item.name,
            summary = item.description,
            checked = checked,
            onCheckedChange = { toggle(it) },
        )
    }
}

@Composable
private fun UnavailableFeatureRow(
    item: SwitchFeature,
    reason: String,
    checked: Boolean,
    onDisable: () -> Unit,
) {
    // isPlaceholder 同时涵盖尚未解析和已确认缺失，不把未完成的检测说成版本不兼容。
    val pending = item.dexDelegates.any { it.getDescriptorString().isNullOrEmpty() }
    val badge = if (pending) "兼容性待确认" else "当前微信版本不支持"
    val detail = if (pending) "尚未完成兼容性检测，暂时不能开启。"
        else reason.removePrefix("当前微信版本").removeSuffix("，该功能不可用").ifBlank { reason }
    val tile = if (pending) Tile.Blue else Tile.Orange
    val hasSwitch = item !is ClickableFeature || !item.noSwitchWidget

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
            .background(Dashboard.canvas, RoundedCornerShape(12.dp)).padding(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                DashboardText(item.name, color = Dashboard.ink, fontSize = 15.sp,
                    lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
                DashboardText(badge, Modifier.padding(top = 4.dp)
                    .background(tile.fill, RoundedCornerShape(12.dp)).padding(horizontal = 9.dp, vertical = 2.dp),
                    color = tile.tint, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium)
            }
            if (hasSwitch) {
                // 已保存的旧设置仍可手动关闭；展示时不改偏好，也不允许重新开启。
                DashboardSwitch(item.name, checked = checked, enabled = checked) { next ->
                    if (checked && !next) onDisable()
                }
            }
        }
        DashboardText(detail, Modifier.padding(top = 6.dp), color = Dashboard.muted,
            fontSize = 13.sp, lineHeight = 19.sp)
        if (hasSwitch && checked) {
            DashboardText("已保留原开关设置，可手动关闭。", Modifier.padding(top = 2.dp),
                color = Dashboard.muted, fontSize = 13.sp, lineHeight = 19.sp)
        }
    }
}
