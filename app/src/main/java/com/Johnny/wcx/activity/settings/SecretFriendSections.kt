package com.Johnny.wcx.activity.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.features.core.BaseFeature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.features.items.secret_friend.*
import com.Johnny.wcx.ui.dashboard.Dashboard
import com.Johnny.wcx.ui.dashboard.DashboardSection
import java.util.IdentityHashMap

internal enum class SecretFriendSection(val title: String, val subtitle: String) {
    HiddenSurfaces("隐藏范围", "朋友圈、标签、转发和其他入口"),
    Notifications("消息提醒", "免打扰、震动和其他提示"),
    TemporaryReveal("临时显示与恢复", "解除方式、锁屏及离开时恢复"),
    EntryAndCopy("入口与提示文字", "长按添加、菜单文案和操作提示"),
}

private data class Placement(val section: SecretFriendSection, val heading: String?, val order: Int)

// Match the actual KSP singletons, never a translated or shared display name.
private val placements by lazy {
    IdentityHashMap<BaseFeature, Placement>().apply {
        fun card(section: SecretFriendSection, heading: String?, vararg features: BaseFeature) {
            features.forEach { put(it, Placement(section, heading, size)) }
        }
        card(SecretFriendSection.HiddenSurfaces, "朋友圈",
            HideMoments, HideMomentsInteraction, HideMomentsGroupIcon, HideMyMoments, ManageHiddenMoments)
        card(SecretFriendSection.HiddenSurfaces, "标签与其他入口",
            HideTagMembers, HideRecentForward, HideStatusPage, HideDiscoverMoments, HideDiscoverEntries)
        card(SecretFriendSection.HiddenSurfaces, "存储与访问",
            HideStorageRecords, HideStorageCache, BlockChat, BlockProfile, BlockScanLogin)
        card(SecretFriendSection.Notifications, null,
            MuteSecretFriend, VibrateOnSecretMsg, RedDotPrompt, BottomBarBold, TeamNotify)
        card(SecretFriendSection.TemporaryReveal, "临时显示",
            SearchCommandTempUnhide, LongPressTitleUnlock, MultiClickTitleUnlock)
        card(SecretFriendSection.TemporaryReveal, "自动恢复", AutoRestoreLockScreen, AutoRestoreOnLeave)
        card(SecretFriendSection.EntryAndCopy, "添加入口", LongPressAddFromChat, LongPressAddFromContacts)
        card(SecretFriendSection.EntryAndCopy, "提示文字", SecretFriendMenuTextConfig, SecretFriendToastToggle)
    }
}

// Keep future registrations accessible until they receive an explicit position.
private val unassigned = Placement(SecretFriendSection.HiddenSurfaces, "其他设置", Int.MAX_VALUE)
private fun placement(item: BaseFeature) = placements[item] ?: unassigned

internal fun secretFriendSectionItems(
    section: SecretFriendSection,
    items: List<BaseFeature>,
): List<BaseFeature> = items.filter { item ->
    SwitchFeature.SECRET_FRIEND_CATEGORY in item.categories &&
        item !== HideConversations && item !== HideSecretContacts && item !== HideSearch &&
        item !== SecretFriendManager && item !== SecretFriendDiagnostics &&
        placement(item).section == section
}.sortedBy { placement(it).order }

@Composable
internal fun SecretFriendSectionScreen(
    section: SecretFriendSection,
    items: List<BaseFeature>,
    masterEnabled: Boolean,
    onBack: () -> Unit,
    renderItem: @Composable (BaseFeature) -> Unit,
) {
    val cards = remember(section, items) {
        secretFriendSectionItems(section, items).groupBy { placement(it).heading }
    }
    Column(
        Modifier.fillMaxSize().background(Dashboard.canvas)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        SecretFriendHeader(section.title, onBack)
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        ) {
            if (!masterEnabled) {
                item(key = "paused") {
                    Text(
                        "密友功能总开关已关闭，各项设置已保留。",
                        Modifier.padding(start = 3.dp, end = 3.dp, bottom = 14.dp),
                        color = Dashboard.muted, fontSize = 13.sp, lineHeight = 19.sp,
                    )
                }
            }
            if (cards.isEmpty()) {
                item(key = "empty") {
                    Text("当前版本暂无相关设置", Modifier.padding(16.dp), color = Dashboard.muted)
                }
            }
            cards.entries.forEachIndexed { cardIndex, (heading, features) ->
                if (heading != null) {
                    item(key = "heading:$cardIndex") { DashboardSection(heading, first = cardIndex == 0) }
                }
                // Virtualize each feature, but keep its extra controls in the same lazy row.
                itemsIndexed(features, key = { index, feature ->
                    "$cardIndex:$index:${feature.javaClass.name}"
                }) { index, feature ->
                    val top = if (index == 0) 18.dp else 0.dp
                    val bottom = if (index == features.lastIndex) 18.dp else 0.dp
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom))
                            .background(Dashboard.card),
                    ) {
                        renderItem(feature)
                        if (index < features.lastIndex) {
                            HorizontalDivider(
                                Modifier.padding(horizontal = 16.dp), color = Dashboard.line,
                            )
                        }
                    }
                }
            }
        }
    }
}
