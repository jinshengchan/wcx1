package com.Johnny.wcx.activity.settings

import android.content.ComponentName
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Icon as DashboardIcon
import androidx.compose.material3.Text as DashboardText
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import com.Johnny.wcx.ui.dashboard.*
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Build_circle
import com.composables.icons.materialsymbols.outlined.Check_circle
import com.composables.icons.materialsymbols.outlined.Phone_android
import com.composables.icons.materialsymbols.outlined.Smartphone
import com.composables.icons.materialsymbols.outlined.Arrow_back
import com.composables.icons.materialsymbols.outlined.Settings
import com.Johnny.wcx.features.items.ai.AiWorkbench
import com.Johnny.wcx.features.items.beautify.ThemeStore
import top.yukonga.miuix.kmp.basic.IconButton
import com.Johnny.wcx.BuildConfig
import com.Johnny.wcx.constants.PackageNames
import com.Johnny.wcx.constants.Preferences
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.AppUpdater
import com.Johnny.wcx.utils.HostInfo
import com.Johnny.wcx.utils.UpdateResult
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.Intent
import com.Johnny.wcx.utils.formatEpoch
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme


// ---------------------------------------------------------------------------
//  Page 0 — Home
// ---------------------------------------------------------------------------

private fun openLsposedManager(context: Context) {
    val managerPackage = "org.lsposed.manager"
    val injectedPackage = "com.android.shell"

    runCatching {
        context.startActivity(
            Intent {
                component = ComponentName(injectedPackage, "$injectedPackage.BugreportWarningActivity")
                addCategory("$managerPackage.LAUNCH_MANAGER")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }.onFailure { WeLogger.e("HomePager", "failed to launch LSPosed manager activity", it) }

    runCatching {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "android.telephony.action.SECRET_CODE"
        } else {
            "android.provider.Telephony.SECRET_CODE"
        }
        context.sendBroadcast(
            Intent(action, "android_secret_code://5776733".toUri()).setPackage("android")
        )
    }.onFailure { WeLogger.e("HomePager", "failed to broadcast LSPosed secret code", it) }
}

/** 安全判断当前是否运行在微信宿主进程内 */
private fun safeIsHost(): Boolean {
    return runCatching { HostInfo.isHost }.getOrDefault(false)
}

/**
 * 安全获取微信版本信息。
 * - 主体App进程：通过 PackageManager 查询（需 Android 11+ queries 声明）
 * - 微信进程内：直接从 HostInfo 读取当前宿主版本
 * 返回 null 表示未检测到微信。
 */
internal fun safeGetWeChatVersionInfo(context: Context): String? {
    // 微信进程内：直接从 HostInfo 读取
    if (safeIsHost()) {
        return runCatching {
            val name = HostInfo.versionName.ifEmpty { return null }
            val code = HostInfo.versionCode
            "微信 $name ($code)"
        }.getOrNull()
    }

    // 主体App进程：通过 PackageManager 查询
    return runCatching {
        val pm = context.packageManager ?: return null
        val info = pm.getPackageInfo(PackageNames.WECHAT, 0)
        val name = info.versionName?.ifEmpty { null } ?: return null
        val code = info.longVersionCode
        "微信 $name ($code)"
    }.getOrNull()
}

/**
 * 识别运行环境：LSPosed / LSPatch / 未知。
 * - 主体App进程：主动探测并缓存到 WePrefs（跨进程共享）
 * - 微信进程内：从 WePrefs 读取缓存值，禁止在微信进程内探测
 */
private fun detectOrReadLspEnvironment(context: Context): String {
    // 微信进程内：从跨进程缓存读取
    if (safeIsHost()) {
        return runCatching {
            WePrefs.getStringOrDef(Preferences.CACHED_LSP_ENVIRONMENT, "未知")
        }.getOrDefault("未知")
    }

    // 主体App进程：主动探测并缓存
    val result = runCatching {
        val pm = context.packageManager ?: return@runCatching "未知"

        val hasLsposed = runCatching {
            pm.getPackageInfo("org.lsposed.manager", 0)
        }.isSuccess
        if (hasLsposed) return@runCatching "LSPosed"

        val hasLspatch = runCatching {
            pm.getPackageInfo("org.lspatch.manager", 0)
        }.isSuccess
        if (hasLspatch) return@runCatching "LSPatch"

        "未知"
    }.getOrDefault("未知")

    // 缓存到 WePrefs 供微信进程读取
    runCatching {
        WePrefs.putString(Preferences.CACHED_LSP_ENVIRONMENT, result)
    }.onFailure {
        WeLogger.e("HomePager", "failed to cache LSP environment", it)
    }

    return result
}

/** 读取 LSPosed API 版本（跨进程缓存），返回显示字符串。 */
private fun safeGetLspApiVersion(): String {
    val apiVersion = runCatching {
        WePrefs.getIntOrDef(Preferences.CACHED_LSP_API_VERSION, 0)
    }.getOrDefault(0)
    if (apiVersion <= 0) return "未知"

    val hotReload = if (apiVersion >= 102) " (支持热重载)" else " (需重启)"
    return "API $apiVersion$hotReload"
}

/** 版本字符串格式化：git+4fcbb76 (73) */
private fun formatLocalVersion(): String {
    val name = BuildConfig.VERSION_NAME.ifEmpty { "未知" }
    return "$name (${BuildConfig.VERSION_CODE})"
}

/** 安全打开外部链接，处理无可用浏览器场景 */
private fun safeOpenUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri())
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }.onFailure {
        WeLogger.e("HomePager", "failed to open url: $url", it)
    }
}

@Composable
internal fun HomePager(
    onOpenSection: (SettingsSection) -> Unit,
    onOpenFeature: (String, String) -> Unit,
    onOpenFeatures: () -> Unit,
    onSwitchLayout: () -> Unit,
    onOpenEnabledFeatures: () -> Unit,
    onOpenModuleHealth: () -> Unit,
    stats: FeatureStatistics,
    onFeaturesChanged: () -> Unit,
) {
    val activity = LocalComponentActivity.current
    val checkUpdate = rememberDashboardUpdateAction()

    var latestVersion by remember { mutableStateOf<String?>(null) }
    var isLatest by remember { mutableStateOf(false) }
    var isChecking by remember { mutableStateOf(true) }

    val wechatVersion = remember { safeGetWeChatVersionInfo(activity) }

    LaunchedEffect(Unit) {
        isChecking = true
        runCatching {
            when (val result = AppUpdater.checkForUpdate()) {
                is UpdateResult.UpdateAvailable -> {
                    val tag = result.info.releaseTag.removePrefix("v").ifEmpty { null }
                    latestVersion = tag
                    isLatest = false
                }
                is UpdateResult.UpToDate -> {
                    latestVersion = null
                    isLatest = true
                }
                is UpdateResult.Error -> {
                    // GitHub 未认证接口是 60 次/小时/IP 共享限流，返回 403 属于正常现象。
                    // 以前这里用 ERROR + 完整堆栈刷屏，用户看日志会误以为模块出错。
                    val cause = result.cause
                    val message = cause?.message.orEmpty()
                    if (message.contains("403") || message.contains("rate limit", true)) {
                        WeLogger.w("HomePager", "检查更新被 GitHub 限流（403），稍后再试")
                    } else {
                        WeLogger.w(
                            "HomePager",
                            "检查更新失败：" + message.ifBlank { cause?.javaClass?.simpleName ?: "未知原因" },
                        )
                    }
                    latestVersion = null
                    isLatest = false
                }
            }
        }.onFailure {
            if (it is CancellationException) throw it
            WeLogger.e("HomePager", "Update check exception", it)
            latestVersion = null
            isLatest = false
        }
        isChecking = false
    }

    DashboardPage(
        title = "WCX1",
        brand = true,
        actions = {
            DashboardLayoutShortcut(toSinglePage = true, onClick = onSwitchLayout)
            DashboardButton(WcxIcons.Search, "搜索功能", onOpenFeatures)
            Spacer(Modifier.width(2.dp))
            DashboardButton(WcxIcons.CircleHelp, "关于 WCX1", { onOpenSection(SettingsSection.ABOUT) })
        },
    ) {
        item {
            ActivationBanner(wechatVersion?.substringBefore(" (")) { onOpenSection(SettingsSection.DEVICE) }
        }
        item {
            DashboardSection("快捷入口")
            DashboardCard {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    Shortcut("AI 助手", WcxIcons.Sparkles, Tile.Blue, Modifier.weight(1f)) { AiWorkbench.onClick(activity) }
                    Shortcut("主题工坊", WcxIcons.Palette, Tile.Purple, Modifier.weight(1f)) { ThemeStore.onClick(activity) }
                    Shortcut("模块自检", WcxIcons.Activity, Tile.Green, Modifier.weight(1f), onOpenModuleHealth)
                    Shortcut("配置备份", WcxIcons.Archive, Tile.Orange, Modifier.weight(1f)) { onOpenSection(SettingsSection.BACKUP) }
                }
            }
        }
        item {
            DashboardSection("功能统计")
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HomeStatistic("模块登记总数", stats.registeredTotal, Tile.Blue, Modifier.weight(1f))
                HomeStatistic("已启用", stats.enabled.size, Tile.Green, Modifier.weight(1f))
            }
        }
        item {
            val enabled = stats.enabled
            DashboardSection(
                "已启用功能",
                action = "查看已启用", onAction = onOpenEnabledFeatures,
            )
            DashboardCard {
                if (enabled.isEmpty()) {
                    DashboardRow("暂未手动启用公开功能", WcxIcons.LayoutGrid, summary = "浏览功能分类", onClick = onOpenFeatures)
                }
                enabled.take(3).forEachIndexed { index, feature ->
                    EnabledDashboardRow(feature, index, onOpenFeature, onFeaturesChanged)
                }
            }
        }
        item {
            DashboardCard(Modifier.padding(top = 16.dp)) {
                val status = when {
                    isChecking -> "正在检查…"
                    latestVersion != null -> "新版本 v$latestVersion"
                    isLatest -> "当前 ${BuildConfig.VERSION_NAME}"
                    else -> "检查失败，点此重试"
                }
                DashboardRow("检查更新", WcxIcons.RefreshCcw, Tile.Green, value = status, onClick = checkUpdate)
            }
        }
    }
}

@Composable
private fun HomeStatistic(label: String, count: Int, tile: Tile, modifier: Modifier) {
    // 窄屏和大字体时让标签自然换到数字下方；两张卡保持等高。
    FlowRow(
        modifier.fillMaxHeight().background(Dashboard.card, RoundedCornerShape(17.dp))
            .padding(horizontal = 12.dp, vertical = 13.dp)
            .background(tile.fill, RoundedCornerShape(11.dp))
            .heightIn(min = 45.dp).padding(horizontal = 10.dp, vertical = 4.dp)
            .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        DashboardText(count.toString(), color = tile.tint, fontSize = 25.sp, lineHeight = 32.sp,
            fontWeight = FontWeight.Bold, letterSpacing = 0.sp)
        DashboardText(label, color = tile.tint, fontSize = 12.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
    }
}

@Composable
private fun ActivationBanner(wechatVersion: String?, onClick: () -> Unit) {
    val gradient = if (LocalDashboardCustomColors.current) {
        Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))
    } else {
        Brush.linearGradient(0f to Color(0xFF194DBE), .64f to Color(0xFF326CF2), 1f to Color(0xFF70ACFF))
    }
    val ink = if (LocalDashboardCustomColors.current) MaterialTheme.colorScheme.onPrimary else Color.White
    BoxWithConstraints(
        Modifier.fillMaxWidth().heightIn(min = 132.dp).clip(RoundedCornerShape(20.dp))
            .background(gradient).clickable(onClick = onClick),
    ) {
        // Leave the text its full width on compact screens or when font scaling is large.
        val artworkWidth = (maxWidth - 190.dp * LocalDensity.current.fontScale).coerceIn(0.dp, 166.dp)
        if (artworkWidth > 72.dp) {
            LayerArtwork(Modifier.align(Alignment.CenterEnd).width(artworkWidth).height(132.dp))
        }
        Column(Modifier.padding(start = 18.dp, top = 18.dp, end = artworkWidth + 4.dp, bottom = 15.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DashboardIcon(WcxIcons.CircleCheck, null, Modifier.size(22.dp), tint = ink)
                Spacer(Modifier.width(7.dp))
                DashboardText("模块已激活", color = ink, fontSize = 19.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(5.dp))
            DashboardText(listOfNotNull(BuildConfig.VERSION_NAME, wechatVersion).joinToString("   ·   "),
                fontSize = 13.sp, lineHeight = 20.sp, color = ink)
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.background(Color.Black.copy(alpha = .09f), RoundedCornerShape(18.dp))
                    .border(1.dp, ink.copy(alpha = .34f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DashboardText("设备与环境", color = ink, fontSize = 12.sp, lineHeight = 18.sp)
                Spacer(Modifier.width(3.dp))
                DashboardIcon(WcxIcons.ChevronRight, null, Modifier.size(13.dp), tint = ink)
            }
        }
    }
}

// Decorative artwork in density-independent design coordinates; no bitmap or offscreen layer.
@Composable
internal fun LayerArtwork(modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(0.dp))) {
        val ratio = size.width / 166f
        withTransform({
            translate(0f, (size.height - 136f * ratio) / 2f)
            scale(ratio, ratio, Offset.Zero)
        }) {
            for (i in -6..8) {
                val y = i * 18f
                drawLine(Color.White.copy(.14f), Offset(0f, y), Offset(166f, y + 94f), .8f)
                drawLine(Color.White.copy(.14f), Offset(0f, y), Offset(166f, y - 94f), .8f)
            }
            for (layer in 2 downTo 0) {
                val y = 59f + 16f * layer
                val plate = Path().apply {
                    moveTo(80f, y - 33f)
                    quadraticTo(90f, y - 39f, 100f, y - 33f)
                    lineTo(148f, y - 6f)
                    quadraticTo(159f, y, 148f, y + 6f)
                    lineTo(100f, y + 33f)
                    quadraticTo(90f, y + 39f, 80f, y + 33f)
                    lineTo(32f, y + 6f)
                    quadraticTo(21f, y, 32f, y - 6f)
                    close()
                }
                val colors = when (layer) {
                    0 -> listOf(Color(0xFFDDF7FF), Color(0xFF95C7FF))
                    1 -> listOf(Color(0xFF78ADFF), Color(0xFF3270EE))
                    else -> listOf(Color(0x664880EA), Color(0x334880EA))
                }
                drawPath(plate, Brush.horizontalGradient(colors, 27f, 152f))
                drawPath(plate, Color.White.copy(if (layer == 2) .42f else .86f), style = Stroke(1f))
            }
            val points = listOf(Offset(76f, 40f), Offset(63f, 60f), Offset(100f, 53f), Offset(87f, 74f), Offset(126f, 67f))
            points.zipWithNext { a, b -> drawLine(Color(0xFF2961D8), a, b, 6.5f, StrokeCap.Round) }
            for ((x, y, r) in listOf(Triple(31f, 31f, 7f), Triple(139f, 113f, 10f))) {
                drawLine(Color.White, Offset(x - r, y), Offset(x + r, y), 2f)
                drawLine(Color.White, Offset(x, y - r), Offset(x, y + r), 2f)
            }
        }
    }
}

@Composable
private fun Shortcut(label: String, icon: ImageVector, tile: Tile, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.heightIn(min = 87.dp).clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DashboardTile(icon, tile, 40.dp, 22.dp)
        DashboardText(label, color = Dashboard.ink, fontSize = 13.sp, lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp, textAlign = TextAlign.Center)
    }
}

@Composable
internal fun DeviceInfoScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    MiuixListScaffold(title = "设备与环境", navigationIcon = {
        IconButton(onClick = onBack) { Icon(MaterialSymbols.Outlined.Arrow_back, "返回") }
    }) {
        item {
            SystemInfoCard(remember { safeGetWeChatVersionInfo(context) }, remember { detectOrReadLspEnvironment(context) },
                remember { safeGetLspApiVersion() }, !safeIsHost())
        }
        item {
            Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                PrefArrow("打开 LSPosed 管理器", icon = MaterialSymbols.Outlined.Settings) { openLsposedManager(context) }
            }
        }
        item { Spacer(Modifier.height(CONTENT_BOTTOM_INSET)) }
    }
}

@Composable
private fun SystemInfoCard(wechatVersion: String?, lspEnvironment: String, lspApiVersion: String, showLspEnvironment: Boolean) {
    Card {
        Column(modifier = Modifier.fillMaxWidth()) {
            // ① 微信版本
            InfoRow(
                icon = {
                    Icon(
                        imageVector = MaterialSymbols.Outlined.Smartphone,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                },
                title = "微信版本",
                content = wechatVersion ?: "未检测到微信",
                showDivider = true,
            )
            // ② 运行环境 — 仅在主体App进程显示，微信进程内不显示
            if (showLspEnvironment) {
                InfoRow(
                    icon = {
                        Icon(
                            imageVector = MaterialSymbols.Outlined.Check_circle,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    title = "运行环境",
                    content = lspEnvironment.ifEmpty { "未知" },
                    showDivider = true,
                )
            }
            // ③ LSPosed API 版本
            if (showLspEnvironment && lspApiVersion != "未知") {
                InfoRow(
                    icon = {
                        Icon(
                            imageVector = MaterialSymbols.Outlined.Build_circle,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp),
                        )
                    },
                    title = "LSPosed API",
                    content = lspApiVersion,
                    showDivider = true,
                )
            }
            // ④ 构建时间
            InfoRow(
                icon = {
                    Icon(
                        imageVector = MaterialSymbols.Outlined.Build_circle,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                },
                title = "构建时间",
                content = runCatching { formatEpoch(BuildConfig.BUILD_TIMESTAMP, true) }.getOrDefault("未知"),
                showDivider = true,
            )
            // ⑤ Android 版本
            InfoRow(
                icon = {
                    Icon(
                        imageVector = MaterialSymbols.Outlined.Phone_android,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                },
                title = "Android 版本",
                content = "${Build.VERSION.RELEASE.orEmpty().ifEmpty { "未知" }} (API ${Build.VERSION.SDK_INT})",
                showDivider = true,
            )
            // ⑥ 设备型号
            InfoRow(
                icon = {
                    Icon(
                        imageVector = MaterialSymbols.Outlined.Smartphone,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                },
                title = "设备型号",
                content = "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}".trim().ifEmpty { "未知" },
                showDivider = true,
            )
            // ⑦ 系统架构
            InfoRow(
                icon = {
                    Icon(
                        imageVector = MaterialSymbols.Outlined.Smartphone,
                        contentDescription = null,
                        tint = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                },
                title = "系统架构",
                content = Build.SUPPORTED_ABIS?.joinToString(", ")?.ifEmpty { "未知" } ?: "未知",
                showDivider = false,
            )
        }
    }
}

@Composable
private fun InfoRow(
    icon: @Composable () -> Unit,
    title: String,
    content: String,
    showDivider: Boolean,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(modifier = Modifier.size(24.dp)) {
                icon()
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = content,
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 54.dp)
                    .height(0.5.dp)
                    .background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.15f)),
            )
        }
    }
}
