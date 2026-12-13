package com.Johnny.wcx.activity.settings

import com.Johnny.wcx.constants.Preferences
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.FeaturesProvider
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.preferences.WePrefs

/** 首页、已启用列表和统计面板共用同一份快照，不受当前搜索词影响。 */
internal data class FeatureStatistics(
    val enabled: List<SwitchFeature>,
    val groups: List<Group>,
) {
    data class Group(val title: String, val enabled: Int, val total: Int)
    val total: Int = groups.sumOf { it.total }
}

private val groupByCategory = buildMap {
    FEATURE_GROUPS.forEach { (title, categories) ->
        categories.forEach { (category, _) -> put(category, title) }
    }
    // 这两类没有单独的分类入口，但可从功能页搜索并打开。
    put("脚本 (Python)", "系统与工具")
    put("稳定性", "系统与工具")
}

internal fun featureStatistics(): FeatureStatistics {
    val seen = mutableSetOf<String>()
    val enabled = mutableListOf<SwitchFeature>()
    val totals = mutableMapOf<String, Int>()
    val enabledCounts = mutableMapOf<String, Int>()
    for (item in FeaturesProvider.ALL_HOOK_ITEMS) {
        // 先过滤再去重：同名公开项与密友项可能共用一个配置键。
        if (item !is SwitchFeature || SwitchFeature.SECRET_FRIEND_CATEGORY in item.categories ||
            item.name in CATEGORY_HIDDEN_ITEMS || item.unavailableReason != null
        ) continue
        // 跨分类功能只归到它的第一个公开分类，与点击已启用行时打开的详情一致。
        val group = item.categories.firstNotNullOfOrNull { groupByCategory[it] } ?: continue
        if (!seen.add(item.name)) continue
        totals[group] = totals.getOrDefault(group, 0) + 1
        // 独立操作也算功能，但没有开关的入口不参与已启用统计。
        if (item is ClickableFeature && item.noSwitchWidget) continue
        if (WePrefs.containsKey(item.name) && item.configuredEnabled &&
            (!item.underArticleAdMaster || Preferences.articleAdMasterEnabled)
        ) {
            enabled += item
            enabledCounts[group] = enabledCounts.getOrDefault(group, 0) + 1
        }
    }
    return FeatureStatistics(enabled, FEATURE_GROUPS.map { (title, _) ->
        FeatureStatistics.Group(title, enabledCounts.getOrDefault(title, 0), totals.getOrDefault(title, 0))
    })
}
