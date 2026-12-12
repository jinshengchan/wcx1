package com.Johnny.wcx.activity.settings

import android.content.ComponentName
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
import com.composables.icons.materialsymbols.outlined.Chevron_right
import com.composables.icons.materialsymbols.outlined.Search
import com.composables.icons.materialsymbols.outlined.Wand_stars
import com.composables.icons.materialsymbols.outlined.Palette
import com.composables.icons.materialsymbols.outlined.Upload
import com.composables.icons.materialsymbols.outlined.Update
import com.composables.icons.materialsymbols.outlined.Settings
import com.Johnny.wcx.ui.content.MiuixSmallTitle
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
private fun safeGetWeChatVersionInfo(context: Context): String? {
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
    onOpenEnabledFeatures: () -> Unit,
    onOpenModuleHealth: () -> Unit,
) {
    val activity = LocalComponentActivity.current
    val enabled = enabledSettingsFeatures()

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
            WeLogger.e("HomePager", "Update check exception", it)
            latestVersion = null
            isLatest = false
        }
        isChecking = false
    }

    MiuixListScaffold(
        title = "WCX1",
        actions = {
            IconButton(onClick = onOpenFeatures) {
                Icon(MaterialSymbols.Outlined.Search, contentDescription = "搜索功能")
            }
        },
    ) {
        item {
            val colors = MaterialTheme.colorScheme
            Row(
                Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(colors.primary, colors.primary.copy(alpha = 0.88f))))
                    .clickable { onOpenSection(SettingsSection.DEVICE) }.padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(MaterialSymbols.Outlined.Check_circle, null, tint = colors.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text("模块已激活", color = colors.onPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(listOfNotNull(BuildConfig.VERSION_NAME, wechatVersion).joinToString(" · "),
                        fontSize = 13.sp, color = colors.onPrimary)
                    Row(Modifier.padding(top = 6.dp).background(colors.onPrimary.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("设备与环境", color = colors.onPrimary, fontSize = 13.sp)
                        Icon(MaterialSymbols.Outlined.Chevron_right, null, Modifier.size(16.dp), tint = colors.onPrimary)
                    }
                }
                Canvas(Modifier.size(84.dp)) {
                    val w = size.width
                    val points = listOf(0.1f to 0.34f, 0.3f to 0.72f, 0.5f to 0.34f, 0.7f to 0.72f, 0.9f to 0.34f)
                    for (layer in 2 downTo 0) {
                        val y = w * (layer - 1) * 0.13f
                        points.zipWithNext { a, b ->
                            drawLine(colors.onPrimary.copy(alpha = if (layer == 0) 0.94f else 0.22f),
                                Offset(a.first * w, a.second * w + y), Offset(b.first * w, b.second * w + y),
                                strokeWidth = w * 0.1f, cap = StrokeCap.Round)
                        }
                    }
                }
            }
        }
        item {
            MiuixSmallTitle(text = "快捷入口", modifier = Modifier.padding(top = 12.dp))
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Shortcut("AI 助手", MaterialSymbols.Outlined.Wand_stars, Modifier.weight(1f)) { AiWorkbench.onClick(activity) }
                    Shortcut("主题工坊", MaterialSymbols.Outlined.Palette, Modifier.weight(1f)) { ThemeStore.onClick(activity) }
                    Shortcut("模块自检", MaterialSymbols.Outlined.Build_circle, Modifier.weight(1f), onOpenModuleHealth)
                    Shortcut("配置备份", MaterialSymbols.Outlined.Upload, Modifier.weight(1f)) { onOpenSection(SettingsSection.BACKUP) }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                MiuixSmallTitle(text = "已启用 · ${enabled.size}", modifier = Modifier.weight(1f))
                Text("查看全部", modifier = Modifier.clickable(onClick = onOpenEnabledFeatures).padding(14.dp),
                    color = MiuixTheme.colorScheme.primary, fontSize = 14.sp)
            }
            Card(Modifier.fillMaxWidth()) {
                if (enabled.isEmpty()) {
                    PrefArrow("暂未手动启用公开功能", "浏览功能分类", onClick = onOpenFeatures)
                }
                enabled.take(3).forEach { feature ->
                    val category = feature.categories.first()
                    PrefArrow(feature.displayName, icon = FEATURE_GROUPS.flatMap { it.second }.firstOrNull { it.first == category }?.second) {
                        onOpenFeature(category, feature.name)
                    }
                }
            }
        }
        item {
            MiuixSmallTitle(text = "版本更新", modifier = Modifier.padding(top = 12.dp))
            Card(Modifier.fillMaxWidth()) {
                val status = when {
                    isChecking -> "正在检查更新…"
                    isLatest -> "已是最新版本"
                    latestVersion != null -> "有新版本 $latestVersion"
                    else -> "检查失败，可手动重试"
                }
                PrefArrow(status, "当前版本 ${formatLocalVersion()}", MaterialSymbols.Outlined.Update) {
                    onOpenSection(SettingsSection.ABOUT)
                }
            }
        }
        item { Spacer(Modifier.height(CONTENT_BOTTOM_INSET)) }
    }
}

@Composable
private fun Shortcut(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick).padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsIcon(icon, size = 42.dp)
        Text(label, fontSize = 13.sp, textAlign = TextAlign.Center)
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
