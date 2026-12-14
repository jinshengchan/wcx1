package com.Johnny.wcx.activity.settings.ai

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.ui.dashboard.WcxIcons
import com.Johnny.wcx.ai.group.GroupDigestStore
import java.time.LocalDate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.ai.AiAssistantTools
import com.Johnny.wcx.ai.AiFriendEvent
import com.Johnny.wcx.ai.AiFriendEvents
import com.Johnny.wcx.ai.AiProfileStore
import com.Johnny.wcx.ai.AiProfileSummary
import com.Johnny.wcx.ai.AiTodaySummary
import com.Johnny.wcx.ai.group.GroupDigestSummary
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.features.ai.AiForegroundText
import com.Johnny.wcx.siwc.SiwcTextTask
import com.Johnny.wcx.siwc.SiwcUse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class OverviewSnapshot(
    val friends: List<AiProfileSummary>,
    val events: Map<String, List<AiFriendEvent>>,
    val day: LocalDate,
    val eventCount: Int,
)

internal fun AiProfileSummary.overviewName(): String = remark.ifBlank { nickname.ifBlank { wxId } }

@Composable
internal fun AiOverviewSections(
    context: Context,
    account: String,
    onFriend: (AiProfileSummary) -> Unit,
    onGroup: (GroupDigestSummary) -> Unit,
) {
    var todayOpen by remember(account) { mutableStateOf(false) }
    var friendsOpen by remember(account) { mutableStateOf(false) }
    var groupsOpen by remember(account) { mutableStateOf(false) }
    val overview by produceState<OverviewSnapshot?>(null, account) {
        while (true) {
            value = withContext(Dispatchers.IO) {
                val day = LocalDate.now()
                val events = AiFriendEvents.overview(account)
                val friends = AiProfileStore.loadIndex(account).profiles.filter { AiAssistantTools.visible(it.wxId) }
                OverviewSnapshot(
                    friends.sortedByDescending { events[it.wxId]?.firstOrNull()?.at ?: 0L },
                    events, day, events.values.sumOf { list -> list.count { it.recordedOn(day) } },
                ).takeIf { AiConfig.isMasterEnabled && AiProfileStore.isCurrentAccount(account) }
            }
            delay(1500)
        }
    }
    val groups by loadDigestGroups(account)
    val snapshot = overview
    if (snapshot == null) {
        WorkbenchStatus("正在读取总览…")
        return
    }
    val friends = if (friendsOpen) snapshot.friends else snapshot.friends.filter { it.autoReplyEnabled }.take(2)
    val sortedGroups = remember(groups) { groups.orEmpty().sortedByDescending { it.lastDigestAt } }
    val shownGroups = if (groupsOpen) sortedGroups else sortedGroups.take(3)
    // Count actual reports, not groups. Re-read only when a digest timestamp or the date changes.
    val updates = remember(sortedGroups) { sortedGroups.associate { it.groupId to it.lastDigestAt } }
    val reportCount by produceState<Int?>(null, account, updates, snapshot.day) {
        value = withContext(Dispatchers.IO) {
            updates.entries.sumOf { (id, at) ->
                if (at <= 0L || aiDate(at) != snapshot.day || !AiAssistantTools.visible(id)) 0
                else GroupDigestStore.readConfig(id, account)?.digests.orEmpty().count { aiDate(it.createdAt) == snapshot.day }
            }
        }
    }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item {
            TodayBanner(snapshot.day, "${snapshot.eventCount} 条好友动态 · ${reportCount ?: "…"} 份群摘要", todayOpen) {
                todayOpen = !todayOpen
            }
        }
        if (todayOpen) item {
            AiPanel(Modifier.padding(top = 12.dp)) {
                Column(Modifier.padding(16.dp)) { TodayOverview(context, account) }
            }
        }
        item { OverviewHeading("好友动态", friendsOpen) { friendsOpen = !friendsOpen } }
        if (friends.isEmpty()) item {
            AiPanel {
                AiHint(if (snapshot.friends.isEmpty()) "可在「好友」中添加档案。" else "未开启自动回复，点「全部」查看已有档案。",
                    Modifier.padding(16.dp))
            }
        }
        itemsIndexed(friends, key = { _, f -> "friend:${f.wxId}" }) { index, friend ->
            val events = snapshot.events[friend.wxId].orEmpty()
            val event = events.firstOrNull()
            val tag = event?.title?.substringBefore('：')?.takeIf { it.length in 1..4 && event.detail.isNotBlank() }
            OverviewItem(
                first = index == 0, last = index == friends.lastIndex, name = friend.overviewName(),
                avatar = friend.avatarUrl, group = false, unread = events.count { !it.read },
                timestamp = event?.let { aiTimestamp(it.at, snapshot.day) }.orEmpty(),
                detail = event?.let { if (tag != null) it.detail else it.title }
                    ?: if (friend.autoReplyEnabled) "暂无重要事件" else "自动回复已关闭",
                badge = if (!friend.autoReplyEnabled) "已关闭" else tag,
                tint = if (index % 2 == 0) AiTint.ORANGE else AiTint.GREEN,
            ) { onFriend(friend) }
        }
        item { OverviewHeading("群聊摘要", groupsOpen) { groupsOpen = !groupsOpen } }
        if (shownGroups.isEmpty()) item {
            AiPanel {
                AiHint(if (groups == null) "正在读取群聊…" else "可在「群聊」中添加群聊。", Modifier.padding(16.dp))
            }
        }
        itemsIndexed(shownGroups, key = { _, g -> "group:${g.groupId}" }) { index, group ->
            val status = listOfNotNull(group.workTask.takeIf { it.isNotBlank() }, group.workPercent?.let { "$it%" })
            OverviewItem(
                first = index == 0, last = index == shownGroups.lastIndex,
                name = group.name.ifBlank { group.groupId }, avatar = group.avatarUrl, group = true,
                unread = group.unread, timestamp = if (group.lastDigestAt > 0L) aiTimestamp(group.lastDigestAt, snapshot.day) else "",
                detail = group.lastHeadline.ifBlank { group.statusLabel() }, progress = status.joinToString(" · "),
            ) { onGroup(group) }
        }
    }
}

@Composable
private fun TodayOverview(context: Context, account: String) {
    val scope = rememberCoroutineScope()
    var revision by remember(account) { mutableIntStateOf(0) }
    var loaded by remember(account) { mutableStateOf(false) }
    var generating by remember(account) { mutableStateOf(false) }
    var error by remember(account) { mutableStateOf("") }
    val route = AiConfig.manualRoute(SiwcUse.DAILY_REPORT, account)
    val chatGpt = route?.kind == AiConfig.ManualKind.CHATGPT
    val today by produceState<AiTodaySummary.Source?>(null, account, revision, route) {
        value = null
        loaded = false
        if (route == null || chatGpt) return@produceState
        while (true) {
            value = withContext(Dispatchers.IO) { AiTodaySummary.read(account) }
            loaded = true
            delay(4_000)
        }
    }
    val source = today
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            chatGpt -> {
                WorkbenchStatus("只整理你提供的文字，不读取或写回今日记录。")
                TextButton(onClick = { AiForegroundText.open(context, account, SiwcTextTask.DAILY_REPORT) }) {
                    Text("用 ChatGPT 整理今天")
                }
            }
            route == null -> WorkbenchStatus("请重新检查即时每日总结的模型。")
            !loaded -> WorkbenchStatus("正在读取今日记录…")
            source == null -> WorkbenchStatus("今天还没有记录。")
            else -> {
                WorkbenchStatus(source.stats)
                val cached = source.cached
                if (cached != null) {
                    Text(cached)
                } else {
                    source.preview.forEach { WorkbenchStatus(it) }
                    val model = AiConfig.selection(AiConfig.Purpose.TOOLS, SiwcUse.DAILY_REPORT)?.takeIf { it.account == account }
                    if (model != null) TextButton(enabled = !generating, onClick = {
                        confirmAiAction(
                            context, "整理今日记录",
                            "会把今天已保存的好友事件标题、群摘要与待办，以及当前工作群任务发送给 ${model.displayName()}。",
                            "整理",
                        ) {
                            generating = true
                            error = ""
                            scope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        val binding = checkNotNull(AiConfig.capture(AiConfig.Purpose.TOOLS, SiwcUse.DAILY_REPORT)?.takeIf {
                                            it.id == model.id && it.account == account
                                        }) { "微信账号或模型已变化，请重新确认" }
                                        AiTodaySummary.generate(source, binding)
                                    }
                                    revision++
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = e.message ?: "今日总结生成失败"
                                } finally {
                                    generating = false
                                }
                            }
                        }
                    }) { Text(if (generating) "正在整理…" else "整理今天") }
                }
            }
        }
        if (error.isNotBlank()) WorkbenchStatus(error)
    }
}

@Composable
private fun OverviewHeading(title: String, expanded: Boolean, toggle: () -> Unit) {
    AiHeading(title) {
        Row(Modifier.clickable(onClick = toggle).heightIn(min = 48.dp).padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (expanded) "收起" else "全部", color = AiTint.BLUE.ink, fontSize = 14.sp)
            Icon(WcxIcons.ChevronRight, null, Modifier.size(15.dp), tint = AiTint.BLUE.ink)
        }
    }
}

@Composable
private fun OverviewItem(
    first: Boolean, last: Boolean, name: String, avatar: String, group: Boolean, unread: Int,
    timestamp: String, detail: String, badge: String? = null, tint: AiTint = AiTint.BLUE,
    progress: String = "", onClick: () -> Unit,
) {
    AiPanel(first = first, last = last) {
        if (!first) AiDivider(74.dp)
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 75.dp)
            .padding(horizontal = 15.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AiAvatar(avatar, group, unread)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(name, Modifier.weight(1f, fill = false), fontSize = 16.sp, lineHeight = 22.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (badge != null) AiChip(badge, tint, compact = true)
                    }
                    if (timestamp.isNotBlank()) AiHint(timestamp, Modifier.padding(start = 6.dp))
                }
                Text(detail, color = AiTone.hint, fontSize = 14.sp, lineHeight = 21.sp, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                if (progress.isNotBlank()) AiHint(progress, lines = 2)
            }
        }
    }
}

@Composable
internal fun AiOverviewFriendHistory(context: Context, account: String, friend: AiProfileSummary) {
    val scope = rememberCoroutineScope()
    var revision by remember(account, friend.wxId) { mutableIntStateOf(0) }
    var error by remember(account, friend.wxId) { mutableStateOf("") }
    val events by produceState<List<AiFriendEvent>?>(null, account, friend.wxId, revision) {
        while (true) {
            val displayed = withContext(Dispatchers.IO) {
                AiFriendEvents.overview(account)[friend.wxId].orEmpty()
            }
            value = displayed
            val unread = displayed.filterNot { it.read }.mapTo(HashSet()) { it.sourceId }
            if (unread.isNotEmpty()) withContext(Dispatchers.IO) { AiFriendEvents.markRead(account, friend.wxId, unread) }
            delay(1500)
        }
    }
    val history = events
    if (history == null) {
        WorkbenchStatus("正在读取好友事件…")
    } else if (history.isEmpty()) {
        WorkbenchStatus("暂无重要事件。")
    } else {
        LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    WorkbenchStatus("共 ${history.size} 条")
                    TextButton(onClick = {
                        confirmAiAction(context, "清空好友事件", "清空「${friend.overviewName()}」的全部事件？好友档案会保留。", "清空") {
                            scope.launch {
                                val saved = withContext(Dispatchers.IO) { AiFriendEvents.clear(account, friend.wxId) }
                                error = if (saved) "" else "清空失败，请重新打开总览。"
                                if (saved) revision++
                            }
                        }
                    }) { Text("清空") }
                }
                if (error.isNotBlank()) WorkbenchStatus(error)
            }
            items(history.size) { index ->
                val event = history[index]
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${index + 1}. ${event.title}", style = MaterialTheme.typography.titleSmall)
                        WorkbenchStatus("记录于 ${timeLabel(event.at)}")
                        if (event.detail.isNotBlank()) Text(event.detail)
                    }
                }
            }
        }
    }
}
