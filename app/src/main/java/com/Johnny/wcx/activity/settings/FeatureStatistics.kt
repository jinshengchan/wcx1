package com.Johnny.wcx.activity.settings

import com.Johnny.wcx.constants.Preferences
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.FeaturesProvider
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.preferences.WePrefs

/** 登记总数沿用旧版口径；已启用与公开列表同源，两者都不受搜索词影响。 */
internal data class FeatureStatistics(
    val registeredTotal: Int,
    val enabled: List<SwitchFeature>,
)

private val publicCategories = buildSet {
    FEATURE_GROUPS.forEach { (_, categories) ->
        categories.forEach { (category, _) -> add(category) }
    }
    // 这两类没有单独的分类入口，但可从功能页搜索并打开。
    add("脚本 (Python)")
    add("稳定性")
}

internal fun featureStatistics(): FeatureStatistics {
    val registered = FeaturesProvider.ALL_HOOK_ITEMS
    val seen = mutableSetOf<String>()
    val enabled = mutableListOf<SwitchFeature>()
    for (item in registered) {
        // 先过滤再去重：同名公开项与密友项可能共用一个配置键。
        if (item !is SwitchFeature || SwitchFeature.SECRET_FRIEND_CATEGORY in item.categories ||
            item.name in CATEGORY_HIDDEN_ITEMS || item.unavailableReason != null
        ) continue
        if (item.categories.none { it in publicCategories } || !seen.add(item.name)) continue
        if (item is ClickableFeature && item.noSwitchWidget) continue
        if (WePrefs.containsKey(item.name) && item.configuredEnabled &&
            (!item.underArticleAdMaster || Preferences.articleAdMasterEnabled)
        ) {
            enabled += item
        }
    }
    return FeatureStatistics(registeredTotal = registered.size, enabled = enabled)
}
