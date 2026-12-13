package com.Johnny.wcx.activity.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.constants.Preferences
import com.Johnny.wcx.features.core.BaseFeature
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.FeaturesProvider
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.features.items.secret_friend.HideConversations
import com.Johnny.wcx.features.items.secret_friend.HideSearch
import com.Johnny.wcx.features.items.secret_friend.HideSecretContacts
import com.Johnny.wcx.features.items.secret_friend.SecretFriendManager
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.ui.dashboard.Dashboard
import com.Johnny.wcx.ui.dashboard.DashboardSwitch
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToast

private fun registeredSecretFriendItems(): List<BaseFeature> =
    FeaturesProvider.ALL_HOOK_ITEMS.filter {
        SwitchFeature.SECRET_FRIEND_CATEGORY in it.categories && it.name !in CATEGORY_HIDDEN_ITEMS
    }

@Composable
internal fun SecretFriendOverviewRoute(
    active: Boolean,
    onBack: () -> Unit,
    onOpenGroup: (SecretFriendSection) -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    val activity = LocalComponentActivity.current
    val items = remember { registeredSecretFriendItems().filterIsInstance<SwitchFeature>() }
    val switches = remember { mutableStateMapOf<SwitchFeature, Boolean>() }
    var masterEnabled by remember { mutableStateOf(Preferences.secretFriendMasterEnabled) }

    LaunchedEffect(active) {
        if (active) {
            masterEnabled = Preferences.secretFriendMasterEnabled
            switches.clear()
        }
    }

    SecretFriendOverview(
        onBack = onBack,
        masterEnabled = masterEnabled,
        onMasterChange = { next ->
            if (next != masterEnabled) {
                masterEnabled = next
                Preferences.secretFriendMasterEnabled = next
                // Match the existing category's master handler. Never rewrite child preferences.
                items.forEach { feature ->
                    feature.isEnabled = if (feature === SecretFriendManager) next
                    else next && WePrefs.getBoolOrFalse(feature.name)
                }
                switches.clear()
            }
        },
        onOpenGroup = onOpenGroup,
        onOpenManager = {
            runCatching { SecretFriendManager.onClick(activity) }.onFailure {
                WeLogger.e("SecretFriendOverview", "Could not open the list manager", it)
                showToast("暂时无法打开密友名单")
            }
        },
        onOpenDiagnostics = onOpenDiagnostics,
        commonSwitch = { name ->
            val desired = when (name) {
                "主页会话隐藏" -> HideConversations
                "通讯录隐藏" -> HideSecretContacts
                "主页搜索隐藏" -> HideSearch
                else -> null
            }
            val feature = items.firstOrNull { it === desired }
            if (feature != null) {
                val configured = switches[feature] ?: feature.configuredEnabled
                val summary = when (name) {
                    "主页会话隐藏" -> "从聊天列表隐藏密友会话"
                    "通讯录隐藏" -> "从通讯录列表隐藏密友"
                    "主页搜索隐藏" -> "从微信主页搜索结果隐藏密友"
                    else -> feature.description
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(name, color = Dashboard.ink, fontSize = 14.sp, lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp)
                        Text(summary, color = Dashboard.muted, fontSize = 12.sp, lineHeight = 18.sp,
                            letterSpacing = 0.sp)
                    }
                    // Label the setting, not the current visibility of a specific contact.
                    DashboardSwitch(name, checked = configured, enabled = masterEnabled) { requested ->
                        if (masterEnabled) {
                            feature.setToggleCompletionCallback {
                                switches[feature] = feature.configuredEnabled
                            }
                            if (feature.onBeforeToggle(requested, activity)) feature.applyToggle(requested)
                        }
                    }
                }
                feature.Ui()
            }
        },
    )
}

@Composable
internal fun SecretFriendSectionRoute(
    section: SecretFriendSection,
    onBack: () -> Unit,
) {
    val registered = remember { registeredSecretFriendItems() }
    val switches = remember(section) { mutableStateMapOf<BaseFeature, Boolean>() }
    val masterEnabled = Preferences.secretFriendMasterEnabled
    SecretFriendSectionScreen(section, registered, masterEnabled, onBack) { item ->
        val feature = item as? SwitchFeature
        val isStandalone = item is ClickableFeature && item.noSwitchWidget
        FeatureRow(
            item = item,
            checked = switches[item] ?: feature?.configuredEnabled ?: false,
            groupPaused = !masterEnabled && feature != null && !isStandalone,
            allowPausedClick = true,
            onCheckedChange = { switches[item] = it },
        )
        item.Ui()
    }
}
