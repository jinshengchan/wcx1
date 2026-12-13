package com.Johnny.wcx.features.items.beautify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.widget.Toast
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.WeLogger
import org.json.JSONObject
import java.util.Calendar

/** 仅在微信进程中监听系统变化，不启动后台服务。 */
internal object ThemeScheduleController {
    private const val KEY = "theme_schedule_device"
    private var registeredApp: Context? = null
    private enum class Pending { ENTRY, CLOCK }
    private var pending: Pending? = null
    private var lastSelection: String? = null
    private var checking = false
    private var missingNotified = false
    private var lastEffective: Triple<String, Long, Boolean>? = null

    fun rule(): ThemeSchedule.Rule? = runCatching {
        val json = JSONObject(WePrefs.getStringOrDef(KEY, "{}"))
        if (!json.optBoolean("enabled", false)) return null
        ThemeSchedule.Rule(json.getString("day"), json.getString("night"),
            ThemeSchedule.parseTime(json.getString("dayStart")), ThemeSchedule.parseTime(json.getString("nightStart")))
    }.getOrNull()

    fun save(rule: ThemeSchedule.Rule?) {
        val json = JSONObject().put("enabled", rule != null)
        if (rule != null) json.put("day", rule.dayThemeId).put("night", rule.nightThemeId)
            .put("dayStart", ThemeSchedule.formatTime(rule.dayStart)).put("nightStart", ThemeSchedule.formatTime(rule.nightStart))
        WePrefs.putString(KEY, json.toString())
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (registeredApp == null) return
            if (pending == null) pending = Pending.CLOCK
            onLauncherReady()
        }
    }

    fun onLauncherEntry(context: Context) {
        if (!ThemeStore.isEnabled || !ThemeStore.wallpaperSwitchOn()) return
        pending = Pending.ENTRY
        if (registeredApp != null) return
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_TICK)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            }
            val app = context.applicationContext
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(receiver, filter)
            registeredApp = app
        }.onFailure { WeLogger.w("ThemeSchedule", "无法监听时间变化：${it.message}") }
    }

    fun onLauncherExit() {
        pending = null
        lastSelection = null
        val app = registeredApp ?: return
        registeredApp = null
        runCatching { app.unregisterReceiver(receiver) }
            .onFailure { WeLogger.w("ThemeSchedule", "撤销时间监听失败：${it.message}") }
    }

    /** 进入主页、分时边界和系统变更复用同一前台判定。聊天中或失焦时留待下次确认。 */
    fun onLauncherReady() {
        val event = pending ?: return
        if (checking || !ThemeStore.isEnabled || !ThemeStore.wallpaperSwitchOn()) return
        val context = ThemeSurface.scheduleLauncher() ?: return
        val notifyMissing = event == Pending.ENTRY
        pending = null
        checking = true
        runCatching {
            val now = Calendar.getInstance()
            val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
            val rule = rule()
            val selected = ThemeSchedule.selectTheme(rule, minute) {
                (BuiltinThemes.find(it) != null || ThemePack.find(it) != null) && ThemeStore.profileSnapshot(it) != null
            }
            if (rule != null && selected == null) {
                if (notifyMissing && !missingNotified) {
                    Toast.makeText(context, "自动主题不可用，请检查日夜主题设置", Toast.LENGTH_LONG).show()
                    missingNotified = true
                }
            }
            // 同一时段内的分钟广播不能反复覆盖用户刚手动应用的主题。
            val changed = selected != null && (notifyMissing || selected != lastSelection) &&
                ThemeStore.applyScheduledTheme(selected)
            lastSelection = selected
            if (rule == null || selected != null) missingNotified = false
            ThemeRuntime.invalidate()
            val effective = ThemeRuntime.current(context)
            val key = effective?.let { Triple(it.themeId, it.revision, it.dark) }
            if (!changed && key != lastEffective) ThemeStore.refreshEffectiveTheme()
            lastEffective = key
        }.onFailure {
            WeLogger.w("ThemeSchedule", "自动主题检查失败：${it.message}")
            if (notifyMissing && !missingNotified) {
                Toast.makeText(context, "自动主题不可用，请检查日夜主题设置", Toast.LENGTH_LONG).show()
                missingNotified = true
            }
        }
        checking = false
    }
}
