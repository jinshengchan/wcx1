package com.Johnny.wcx.features.items.moments

import android.app.AlertDialog
import androidx.activity.ComponentActivity
import com.Johnny.wcx.features.api.core.WeDatabaseListenerApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.HostInfo

@Feature(name = "朋友圈查询增强", categories = ["朋友圈"], description = "朋友圈顶栏按日期查看本机历史，增强个人相册查询")
object EnhanceQuery : ClickableFeature(), WeDatabaseListenerApi.IQueryListener {

    private const val TAG = "EnhanceQuery"
    internal var cacheMedia by WePrefs.prefOption("moments_calendar_cache_media", false)

    override fun onClick(context: ComponentActivity) {
        AlertDialog.Builder(context)
            .setTitle("朋友圈日历")
            .setMultiChoiceItems(arrayOf("预加载日历中可见的图片和视频（关闭时点按加载，缓存上限 128 MB）"), booleanArrayOf(cacheMedia)) {
                _, _, checked -> cacheMedia = checked
            }
            .setPositiveButton("完成", null)
            .show()
    }

    override fun onEnable() {
        WeDatabaseListenerApi.addListener(this)
        HostInfo.application.registerActivityLifecycleCallbacks(MomentCalendar)
    }

    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        HostInfo.application.unregisterActivityLifecycleCallbacks(MomentCalendar)
        MomentCalendar.detach()
    }

    override fun onQuery(sql: String): String? {
        val rewritten = rewriteSql(sql)

        if (rewritten != sql) {
            WeLogger.i(TAG, "enhanced moments SQL query")
            return rewritten
        }

        return null
    }

    private fun rewriteSql(sql: String): String {
        if (!sql.contains("select *,rowid from SnsInfo", false)) return sql

        if (!sql.contains("WHERE SnsInfo.userName=", false)) return sql
        return sql.replace(SOURCE_TYPE_FILTER, SOURCE_TYPE_FILTER_ENHANCED)
            .replace("(snsId >= ", "(1=1 or snsId >= ")
            .replace("(sourceType & 2 != 0 )", "(1=1)")
    }

    private const val SOURCE_TYPE_FILTER =
        "(sourceType in (8,264,10,266,12,268,14,270,24,280,26,282,28,284,30,286,72,328,74,330,76,332,78,334,88,344,90,346,92,348,94,350,136,392,138,394,140,396,142,398,152,408,154,410,156,412,158,414,200,456,202,458,204,460,206,462,216,472,218,474,220,476,222,478))"

    private const val SOURCE_TYPE_FILTER_ENHANCED =
        "(sourceType in (0,2,8,264,10,266,12,268,14,270,24,280,26,282,28,284,30,286,72,328,74,330,76,332,78,334,88,344,90,346,92,348,94,350,136,392,138,394,140,396,142,398,152,408,154,410,156,412,158,414,200,456,202,458,204,460,206,462,216,472,218,474,220,476,222,478))"
}
