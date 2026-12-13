package com.Johnny.wcx.features.items.payment

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.util.LruCache
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.core.net.toUri
import dev.ujhhgtg.reflekt.utils.createInstance
import com.Johnny.wcx.activity.RedPacketStatsPreview
import com.Johnny.wcx.dexkit.abc.IResolveDex
import com.Johnny.wcx.dexkit.dsl.dexClass
import com.Johnny.wcx.dexkit.dsl.dexMethod
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.WeDatabaseListenerApi
import com.Johnny.wcx.features.api.core.WeMessageApi
import com.Johnny.wcx.features.api.core.models.MessageInfo
import com.Johnny.wcx.features.api.core.models.MessageType
import com.Johnny.wcx.features.api.net.WeNetSceneApi
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.items.payment.stats.RedPacketStatsManager
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.ContactsSelector
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.showToast
import com.Johnny.wcx.utils.strings.isGroupChatWxId
import org.json.JSONObject
import java.math.BigDecimal
import java.util.IdentityHashMap
import kotlin.concurrent.thread
import kotlin.random.Random

@SuppressLint("DiscouragedApi")
@Feature(name = "自动抢红包", categories = ["红包与支付"], description = "监听消息并自动拆开红包")
object AutoOpenRedPackets : ClickableFeature(), WeDatabaseListenerApi.IInsertListener,
    IResolveDex {

    private const val TAG = "AutoOpenRedPackets"

    private val classReceiveLuckyMoney by dexClass {
        matcher {
            methods {
                add {
                    name = "<init>"
                    usingEqStrings("MicroMsg.NetSceneReceiveLuckyMoney")
                }
            }
        }
    }
    private val classOpenLuckyMoney by dexClass {
        matcher {
            methods {
                add {
                    name = "<init>"
                    usingEqStrings("MicroMsg.NetSceneOpenLuckyMoney")
                }
            }
        }
    }
    private val methodReceiveOnGYNetEnd by dexMethod {
        matcher {
            declaredClass(classReceiveLuckyMoney.clazz)
            name = "onGYNetEnd"
            paramCount = 3
        }
    }
    private val methodOpenOnGYNetEnd by dexMethod {
        matcher {
            declaredClass(classOpenLuckyMoney.clazz)
            name = "onGYNetEnd"
            paramCount = 3
        }
    }

    private val packetLock = Any()
    private val pendingPackets = mutableMapOf<PacketKey, RedPacketInfo>()
    private val pendingRequests = IdentityHashMap<Any, RedPacketInfo>()
    private val completedPackets = LruCache<PacketKey, Unit>(4096)

    private var packetNotif by WePrefs.prefOption("red_packet_notification", false)
    private var packetSelf by WePrefs.prefOption("red_packet_self", false)
    private var packetUseWhitelist by WePrefs.prefOption("red_packet_use_whitelist", false)
    private var packetWhitelist by WePrefs.prefOption("red_packet_whitelist", emptySet())
    private var packetBlacklist by WePrefs.prefOption("red_packet_blacklist", emptySet())
    private var packetAutoReply by WePrefs.prefOption("red_packet_auto_reply", "")

    // ── 新增：私聊/群聊分离延迟配置 ─────────────────────────────────────────────────
    private var packetDelayMinPrivate by WePrefs.prefOption("red_packet_delay_min_private", "200")
    private var packetDelayMaxPrivate by WePrefs.prefOption("red_packet_delay_max_private", "500")
    private var packetDelayMinGroup by WePrefs.prefOption("red_packet_delay_min_group", "300")
    private var packetDelayMaxGroup by WePrefs.prefOption("red_packet_delay_max_group", "800")
    private var packetDelaySecondMode by WePrefs.prefOption("red_packet_delay_second_mode", false)

    // ── 极速模式 ──────────────────────────────────────────────────────────────────
    private var packetSpeedMode by WePrefs.prefOption("red_packet_speed_mode", false)

    private const val MAX_RETRIES = 3
    private const val MIN_DELAY_MS = 100L // 内置最小延迟保护

    private data class PacketKey(val accountId: String, val sendId: String)

    private class RedPacketInfo(
        val key: PacketKey,
        val nativeUrl: String,
        val talker: String,
        val msgType: Int,
        val channelId: Int,
        val headImg: String = "",
        val nickName: String = "",
        val isSelfSender: Boolean = false,
        val notify: Boolean,
        val reply: String,
    ) {
        val sendId: String get() = key.sendId
        var receiveRetries = 0
    }

    override fun onEnable() {
        WeDatabaseListenerApi.addListener(this)

        methodReceiveOnGYNetEnd.hookAfter {
            val info = takeRequest(thisObject) ?: return@hookAfter
            val json = (args[2] as? JSONObject)?.takeIf { it.matchesPacket(info.sendId) }
            val status = json?.optInt("receiveStatus", -1)
            if (status == 3 || status == 4) {
                finishMissed(info, if (status == 3) "红包已过期" else "红包已被领完", completed = true)
                return@hookAfter
            }
            val timingIdentifier = json?.optString("timingIdentifier").orEmpty()
            if (responseFailed(args, json) || timingIdentifier.isBlank()) {
                if (info.receiveRetries >= MAX_RETRIES) {
                    finishMissed(info, "领取请求重试失败")
                } else {
                    info.receiveRetries++
                    sendReceiveRequest(info, Random.nextLong(200, 1000))
                }
                return@hookAfter
            }

            thread(name = "OpenRedPacketThread") {
                sendPacketRequest(info, "拆开红包请求失败") {
                    classOpenLuckyMoney.clazz.createInstance(
                        info.msgType, info.channelId, info.sendId, info.nativeUrl,
                        info.headImg, info.nickName, info.talker,
                        "v1.0", timingIdentifier, ""
                    )
                }
            }
        }

        methodOpenOnGYNetEnd.hookAfter {
            val info = takeRequest(thisObject) ?: return@hookAfter
            val json = (args[2] as? JSONObject)?.takeIf { it.matchesPacket(info.sendId) }
            val status = json?.optInt("receiveStatus", -1)
            if (status == 3 || status == 4) {
                finishMissed(info, if (status == 3) "红包已过期" else "红包已被领完", completed = true)
                return@hookAfter
            }
            if (responseFailed(args, json)) {
                finishMissed(info, "拆开红包请求失败")
                return@hookAfter
            }

            val amount = json?.optLong("amount", 0) ?: 0L
            if (status != 2 || amount <= 0) {
                finishMissed(info, "未取得实收金额")
                return@hookAfter
            }
            if (!finishPacket(info, completed = true)) return@hookAfter

            val displayAmount = amount / 100.0
            recordStats(info, displayAmount)
            if (info.key.accountId != WeApi.selfWxId) return@hookAfter

            // 自动回复：支持 $amount / $sender / $chat 三个占位符。
            //
            // 注意 Kotlin 字符串转义：字面的 "$amount" 必须写成 "\$amount"，
            // 写成 "\\$amount" 会被解析成「反斜杠 + amount 变量的值」，
            // 导致 replace 永远匹配不到用户填的占位符（历史 bug：回复内容原样带着 $amount 发出去）。
            val reply = info.reply
            if (reply.isNotBlank() && !info.isSelfSender) {
                val replyTalker = info.talker
                val replyChatName = runCatching { WeDatabaseApi.getDisplayName(replyTalker) }.getOrDefault("")
                val replyText = reply
                    .replace("\$amount", "¥$displayAmount")
                    .replace("\$sender", info.nickName)
                    .replace("\$chat", replyChatName)
                // 发送放到独立线程：本回调跑在主线程，而冷启动阶段 DexKit 可能还没定位到
                // 发送组件，awaitSendReady 需要等待最多数秒，绝不能阻塞微信 UI。
                // 旧实现直接调 sendText 且丢弃返回值，失败时仍打印「sent」，问题无法从日志定位。
                thread(name = "WCX-RedPacketReply") {
                    try {
                        if (!WeMessageApi.awaitSendReady(6_000L)) {
                            WeLogger.e(TAG, "red packet auto-reply skipped: send components not ready (talker=$replyTalker)")
                            return@thread
                        }
                        if (!isEnabled || info.key.accountId != WeApi.selfWxId) return@thread
                        if (WeMessageApi.sendText(replyTalker, replyText)) {
                            WeLogger.i(TAG, "sent red packet auto-reply to $replyTalker")
                        } else {
                            WeLogger.e(
                                TAG,
                                "red packet auto-reply not sent (talker=$replyTalker): " +
                                    WeMessageApi.sendTextDiagnostics(),
                            )
                        }
                    } catch (e: Throwable) {
                        // 自动回复失败不能中断抢红包成功处理或通知逻辑。
                        WeLogger.e(TAG, "red packet auto-reply failed (talker=$replyTalker)", e)
                    }
                }
            }

            if (!info.notify) return@hookAfter

            val displayName = runCatching { WeDatabaseApi.getDisplayName(info.talker) }.getOrDefault(info.talker)
            val isGroup = info.talker.isGroupChatWxId
            val sourceLabel = if (isGroup) "群组" else "私聊"
            showToast("抢到${sourceLabel}「${displayName}」中的红包 ¥${displayAmount}")
        }
    }

    private fun responseFailed(args: Array<out Any?>, json: JSONObject?): Boolean =
        json == null || json.optInt("retcode", -1) != 0 ||
            args.take(2).any { it is Number && it.toInt() != 0 }

    private fun JSONObject.matchesPacket(sendId: String): Boolean {
        val callbackId = optString("sendId").ifBlank { optString("sendid") }
        return callbackId.isBlank() || callbackId == sendId
    }

    private fun takeRequest(request: Any?): RedPacketInfo? = synchronized(packetLock) {
        pendingRequests.remove(request)
    }

    private fun sendReceiveRequest(info: RedPacketInfo, delayMillis: Long) {
        thread(name = "ReceiveRedPacketThread") {
            if (delayMillis > 0) Thread.sleep(delayMillis)
            sendPacketRequest(info, "领取请求发送失败") {
                classReceiveLuckyMoney.clazz.createInstance(
                    info.msgType, info.channelId, info.sendId, info.nativeUrl,
                    1, "v1.0", info.talker,
                )
            }
        }
    }

    private fun sendPacketRequest(info: RedPacketInfo, failure: String, createRequest: () -> Any) {
        val request = runCatching(createRequest).onFailure {
            WeLogger.e(TAG, "$failure (sendId=${info.sendId})", it)
            finishMissed(info, failure)
        }.getOrNull() ?: return
        synchronized(packetLock) {
            if (!isEnabled || pendingPackets[info.key] !== info) return
            if (info.key.accountId != WeApi.selfWxId) {
                pendingPackets.remove(info.key)
                return
            }
            pendingRequests[request] = info
        }
        val enqueued = runCatching { WeNetSceneApi.enqueueNetScene(request) }.onFailure {
            WeLogger.e(TAG, "$failure (sendId=${info.sendId})", it)
        }.getOrDefault(false)
        if (!enqueued && takeRequest(request) != null) finishMissed(info, failure)
    }

    private fun finishPacket(info: RedPacketInfo, completed: Boolean): Boolean = synchronized(packetLock) {
        if (!pendingPackets.remove(info.key, info)) return@synchronized false
        if (completed) completedPackets.put(info.key, Unit)
        true
    }

    private fun finishMissed(info: RedPacketInfo, reason: String, completed: Boolean = false) {
        if (!finishPacket(info, completed)) return
        WeLogger.w(TAG, "$reason (sendId=${info.sendId})")
        recordStats(info, 0.0, reason)
    }

    private fun recordStats(info: RedPacketInfo, amount: Double, missedReason: String? = null) {
        if (info.isSelfSender || !RedPacketStatsManager.isEnabled()) return
        RedPacketStatsManager.recordResult(
            accountId = info.key.accountId,
            sendId = info.sendId,
            senderName = info.nickName,
            chatName = runCatching { WeDatabaseApi.getDisplayName(info.talker) }.getOrDefault(""),
            money = amount,
            msgType = redPacketTypeLabel(info.msgType),
            timestamp = System.currentTimeMillis(),
            missedReason = missedReason,
        )
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (table != "message" || !isEnabled) return

        val type = values.getAsInteger("type") ?: 0
        val isKnownRedPacket = MessageType.fromCode(type)?.isRedPacket ?: false
        val isLikelyRedPacket = !isKnownRedPacket && isContentRedPacket(values)

        if (isKnownRedPacket || isLikelyRedPacket) {
            if (isLikelyRedPacket) {
                WeLogger.i(TAG, "detected red packet via content fallback; type=$type")
            } else {
                WeLogger.i(TAG, "detected red packet message; type=$type")
            }
            handleRedPacket(values)
        }
    }

    /**
     * Content-based red packet detection fallback for enterprise WeChat interop groups
     * where the message type code may differ from standard red packet codes.
     * Does NOT try to capture red packets sent directly from enterprise WeChat client.
     */
    private fun isContentRedPacket(values: ContentValues): Boolean {
        val content = values.getAsString("content") ?: return false
        if (!content.contains("nativeurl") || !content.contains("hongbao")) return false

        val talker = values.getAsString("talker") ?: return false
        if (!talker.isGroupChatWxId) return false

        // Only capture red packets from WeChat users in interop groups,
        // NOT from enterprise WeChat client users (openim_/wm_ prefix)
        val senderPrefix = content.substringBefore(":")
        if (senderPrefix.startsWith("openim_") || senderPrefix.startsWith("wm_")) {
            WeLogger.i(TAG, "skipping enterprise WeChat sender in interop group: $senderPrefix")
            return false
        }

        WeLogger.i(TAG, "interop group red packet detected via content: talker=$talker, sender=$senderPrefix")
        return true
    }

    private fun handleRedPacket(values: ContentValues) {
        try {
            val msgInfo = MessageInfo.fromContentValues(values)
            val talker = msgInfo.talker
            val isInteropGroup = talker.endsWith("@im.chatroom")
            if (isInteropGroup) {
                WeLogger.i(TAG, "detected interop group message: talker=$talker")
            }

            if (packetUseWhitelist) {
                if (talker !in packetWhitelist) {
                    WeLogger.i(TAG, "skipping packet from $talker due to not in whitelist")
                    return
                }
            } else {
                if (talker in packetBlacklist) {
                    WeLogger.i(TAG, "skipping packet from $talker due to in blacklist")
                    return
                }
            }

            val content = msgInfo.content
            val isGroupChat = msgInfo.isInGroupChat
            val sender = msgInfo.sender

            // Skip red packets sent by enterprise WeChat (企业微信) users in interop groups
            if (isInteropGroup && (sender.startsWith("openim_") || sender.startsWith("wm_"))) {
                WeLogger.i(TAG, "skipping enterprise WeChat sender in interop group: $sender")
                return
            }

            if (isGroupChat && !RedPacketGroupMemberFilter.shouldGrab(talker, sender)) {
                WeLogger.i(TAG, "skipping packet from $sender in $talker per group member filter")
                return
            }

            var xmlContent = content
            if (!content.startsWith("<") && content.contains(":")) {
                xmlContent = content.substring(content.indexOf(":") + 1).trim()
            }

            val nativeUrl = extractXmlParam(xmlContent, "nativeurl")
            if (nativeUrl.isEmpty()) return

            val uri = nativeUrl.toUri()
            val msgType = uri.getQueryParameter("msgtype")?.toIntOrNull() ?: 1
            val channelId = uri.getQueryParameter("channelid")?.toIntOrNull() ?: 1
            val sendId = uri.getQueryParameter("sendid") ?: ""
            val headImg = extractXmlParam(xmlContent, "headimgurl")
            val nickName = extractXmlParam(xmlContent, "sendertitle")

            if (sendId.isBlank()) return
            val wishing = extractXmlParam(xmlContent, "wishing")
            val title = extractXmlParam(xmlContent, "title")
            if (RedPacketAdvanced.shouldSkipByKeyword(wishing, title)) return

            val template = RedPacketSettings.resolveTemplate(talker)
            if (msgInfo.isSelfSender && !(template?.grabSelf?.enabled ?: packetSelf)) return
            if (template != null) {
                val keywordText = wishing.ifBlank { title }
                if (!template.grab.enabled || !template.isInActiveTime() ||
                    !template.matchesKeyword(keywordText) ||
                    (template.skipKeyword.enabled && template.skipKeyword.matches(keywordText))
                ) return
            }

            val info = RedPacketInfo(
                key = PacketKey(WeApi.selfWxId, sendId),
                nativeUrl = nativeUrl,
                talker = talker,
                msgType = msgType,
                channelId = channelId,
                headImg = headImg,
                nickName = nickName,
                isSelfSender = msgInfo.isSelfSender,
                notify = template?.notification?.enabled ?: packetNotif,
                reply = if (template == null) packetAutoReply else
                    template.autoReply.text.takeIf { template.autoReply.enabled }.orEmpty(),
            )

            val delayTime = template?.delayMillis()?.coerceAtLeast(MIN_DELAY_MS) ?: legacyDelayMillis(isGroupChat)
            synchronized(packetLock) {
                if (!isEnabled || completedPackets.get(info.key) != null || info.key in pendingPackets) return
                pendingPackets[info.key] = info
            }
            sendReceiveRequest(info, delayTime)
        } catch (e: Throwable) {
            WeLogger.e(TAG, "failed to parse red packet data", e)
        }
    }

    private fun legacyDelayMillis(isGroupChat: Boolean): Long {
        if (packetSpeedMode) return MIN_DELAY_MS
        val (minDelay, maxDelay) = if (isGroupChat) {
            (packetDelayMinGroup.toLongOrNull() ?: 300L) to (packetDelayMaxGroup.toLongOrNull() ?: 800L)
        } else {
            (packetDelayMinPrivate.toLongOrNull() ?: 200L) to (packetDelayMaxPrivate.toLongOrNull() ?: 500L)
        }
        val safeMin = maxOf(minDelay, MIN_DELAY_MS)
        val safeMax = maxOf(maxDelay, safeMin)
        return if (safeMax > safeMin) Random.nextLong(safeMin, safeMax) else safeMin
    }

    private fun extractXmlParam(xml: String, tag: String): String {
        val pattern = "<$tag><!\\[CDATA\\[(.*?)]]></$tag>".toRegex()
        val match = pattern.find(xml)
        if (match != null) return match.groupValues[1]
        val patternSimple = "<$tag>(.*?)</$tag>".toRegex()
        val matchSimple = patternSimple.find(xml)
        return matchSimple?.groupValues?.get(1) ?: ""
    }

    /**
     * 红包类型展示文本。
     * 【未验证】微信红包 nativeurl 的 msgtype 参数约定：1=普通红包、2=拼手气红包。
     * 该映射基于公开惯例；若实际含义不同仅影响展示文本，不影响金额统计正确性。
     */
    private fun redPacketTypeLabel(msgType: Int): String = when (msgType) {
        1 -> "普通红包"
        2 -> "拼手气红包"
        else -> "红包(type=$msgType)"
    }

    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        synchronized(packetLock) {
            pendingPackets.clear()
            pendingRequests.clear()
        }
    }

    override fun onClick(context: ComponentActivity) {
        val hostActivity = context
        showComposeDialog(context) {
            var notification by remember { mutableStateOf(packetNotif) }
            var self by remember { mutableStateOf(packetSelf) }
            var secondMode by remember { mutableStateOf(packetDelaySecondMode) }
            var delayInputs by remember {
                val saved = listOf(packetDelayMinPrivate, packetDelayMaxPrivate, packetDelayMinGroup, packetDelayMaxGroup)
                mutableStateOf(saved.map { input ->
                    input.toLongOrNull()?.let { formatDelay(it.coerceAtLeast(0), secondMode) }.orEmpty()
                })
            }
            var speedMode by remember { mutableStateOf(packetSpeedMode) }
            var useWhitelist by remember { mutableStateOf(packetUseWhitelist) }
            var autoReplyInput by remember { mutableStateOf(packetAutoReply) }

            fun readDelayInputs(): List<Long>? = delayInputs.mapIndexed { index, input ->
                if (input.isBlank()) DEFAULT_DELAYS_MS[index]
                else parseDelay(input, secondMode) ?: return null
            }

            fun switchDelayUnit(value: Boolean) {
                val millis = readDelayInputs() ?: run {
                    showToast("请先填写有效的延迟")
                    return
                }
                delayInputs = millis.map { formatDelay(it, value) }
                secondMode = value
            }

            val delayUnit = if (secondMode) "秒" else "毫秒"

            AlertDialogContent(
                title = { Text("自动抢红包") },
                text = {
                    DefaultColumn(Modifier.verticalScroll(rememberScrollState())) {
                        RedPacketStatsPreview(hostActivity)
                        ListItem(
                            modifier = Modifier.clickable { RedPacketSettings.showTemplatesDialog(context) },
                            headlineContent = { Text("红包规则模板") },
                            supportingContent = { Text("新建模板并绑定群聊，全局名单和关键词仍生效") },
                        )
                        ListItem(
                            modifier = Modifier.clickable { useWhitelist = !useWhitelist },
                            trailingContent = { Switch(checked = useWhitelist, onCheckedChange = { useWhitelist = it }) },
                            supportingContent = { Text(if (useWhitelist) "仅对选中联系人抢红包" else "对选中联系人跳过抢红包") },
                            headlineContent = { Text(if (useWhitelist) "黑名单 [> 白名单 <]" else "[> 黑名单 <] 白名单") },
                        )
                        ListItem(
                            modifier = Modifier.clickable {
                                val regularContacts = WeDatabaseApi.getFriends() + WeDatabaseApi.getGroups()
                                val currentList = if (useWhitelist) packetWhitelist else packetBlacklist

                                showComposeDialog(context) {
                                    ContactsSelector(
                                        title = if (useWhitelist) "选择白名单" else "选择黑名单",
                                        contacts = regularContacts,
                                        initialSelectedWxIds = currentList,
                                        onDismiss = onDismiss
                                    ) { selectedIds ->
                                        if (useWhitelist) {
                                            packetWhitelist = selectedIds
                                        } else {
                                            packetBlacklist = selectedIds
                                        }
                                        showToast("已保存 ${selectedIds.size} 个联系人, 重启微信以使更改生效")
                                        onDismiss()
                                    }
                                }
                            },
                            supportingContent = { Text("点击选择联系人") },
                            headlineContent = { Text(if (useWhitelist) "配置白名单" else "配置黑名单") },
                        )
                        ListItem(
                            modifier = Modifier.clickable {
                                RedPacketAdvanced.showListManagerDialog(context, useWhitelist)
                            },
                            headlineContent = { Text("手动管理黑白名单") },
                            supportingContent = { Text("增删联系人微信 ID 或群 ID") },
                        )
                        ListItem(
                            modifier = Modifier.clickable { RedPacketAdvanced.showKeywordFilterDialog(context) },
                            headlineContent = { Text("红包关键词过滤") },
                            supportingContent = { Text("按祝福语或标题筛选，默认关闭") },
                        )
                        ListItem(
                            modifier = Modifier.clickable {
                                RedPacketGroupMemberFilter.showManagerDialog(context)
                            },
                            supportingContent = { Text("为指定群聊按发送成员设置黑/白名单") },
                            headlineContent = { Text("群聊指定群成员") },
                        )
                        ListItem(
                            modifier = Modifier.clickable { notification = !notification },
                            trailingContent = { Switch(checked = notification, onCheckedChange = { notification = it }) },
                            supportingContent = { Text("使用 Toast 显示抢到的金额") },
                            headlineContent = { Text("抢到后通知") },
                        )
                        ListItem(
                            modifier = Modifier.clickable { self = !self },
                            trailingContent = { Switch(checked = self, onCheckedChange = { self = it }) },
                            supportingContent = { Text("领取自己发出的红包时跳过自动回复和金额统计") },
                            headlineContent = { Text("抢自己的红包") },
                        )
                        ListItem(
                            modifier = Modifier.clickable { switchDelayUnit(!secondMode) },
                            trailingContent = { Switch(checked = secondMode, onCheckedChange = ::switchDelayUnit) },
                            headlineContent = { Text("延迟按秒填写") },
                            supportingContent = { Text("当前单位 $delayUnit，切换单位会换算已填写的延迟") },
                        )
                        DELAY_FIELD_LABELS.forEachIndexed { index, label ->
                            TextField(
                                value = delayInputs[index],
                                onValueChange = { value ->
                                    val input = value.replace(',', '.')
                                    val pattern = if (secondMode) SECONDS_INPUT else MILLIS_INPUT
                                    if (pattern.matches(input)) {
                                        delayInputs = delayInputs.toMutableList().apply { set(index, input) }
                                    }
                                },
                                label = { Text("$label ($delayUnit)") },
                                supportingText = {
                                    Text("默认 ${formatDelay(DEFAULT_DELAYS_MS[index], secondMode)} $delayUnit")
                                },
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = if (secondMode) KeyboardType.Decimal else KeyboardType.Number,
                                ),
                                singleLine = true,
                            )
                        }
                        ListItem(
                            modifier = Modifier.clickable { speedMode = !speedMode },
                            trailingContent = { Switch(checked = speedMode, onCheckedChange = { speedMode = it }) },
                            supportingContent = {
                                Text(
                                    "极速模式会跳过随机延迟, 仅使用内置最小延迟 ${MIN_DELAY_MS}ms\n" +
                                    "⚠ 极速模式会提升账号行为异常特征, 存在微信支付限制、账号封禁风险, 请谨慎使用"
                                )
                            },
                            headlineContent = { Text("极速模式 (危险)") },
                        )
                        TextField(
                            value = autoReplyInput,
                            onValueChange = { autoReplyInput = it.trim() },
                            label = { Text("抢到后自动回复 (留空禁用，可用 \$amount / \$sender / \$chat)") },
                            supportingText = { Text("成功抢到红包后向来源对话发送自定义消息\n(使用占位符 \$amount 表示金额)") },
                            singleLine = true,
                        )
                        val sendDiag = remember { WeMessageApi.sendTextDiagnostics() }
                        ListItem(
                            supportingContent = { Text(sendDiag) },
                            headlineContent = { Text("发送组件状态（自动回复依赖）") },
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        val (privateMin, privateMax, groupMin, groupMax) = readDelayInputs() ?: run {
                            showToast("请先填写有效的延迟")
                            return@Button
                        }
                        packetNotif = notification
                        packetSelf = self
                        packetDelayMinPrivate = privateMin.toString()
                        packetDelayMaxPrivate = privateMax.toString()
                        packetDelayMinGroup = groupMin.toString()
                        packetDelayMaxGroup = groupMax.toString()
                        packetDelaySecondMode = secondMode
                        packetSpeedMode = speedMode
                        packetUseWhitelist = useWhitelist
                        packetAutoReply = autoReplyInput
                        onDismiss()
                    }) { Text("确定") }
                },
                dismissButton = { TextButton(onDismiss) { Text("取消") } }
            )
        }
    }

    private val DELAY_FIELD_LABELS = listOf("私聊最小延迟", "私聊最大延迟", "群聊最小延迟", "群聊最大延迟")
    private val DEFAULT_DELAYS_MS = listOf(200L, 500L, 300L, 800L)
    private val MILLIS_INPUT = Regex("[0-9]{0,19}")
    private val SECONDS_INPUT = Regex("[0-9]{0,16}(?:\\.[0-9]{0,3})?")

    // Store milliseconds so toggling the unit never changes the configured delay.
    private fun formatDelay(millis: Long, inSeconds: Boolean): String =
        if (inSeconds) BigDecimal.valueOf(millis, 3).stripTrailingZeros().toPlainString() else millis.toString()

    private fun parseDelay(input: String, inSeconds: Boolean): Long? {
        if (!inSeconds) return input.toLongOrNull()
        val seconds = input.toBigDecimalOrNull() ?: return null
        return runCatching { seconds.movePointRight(3).longValueExact() }.getOrNull()
    }

    override fun onBeforeToggle(newState: Boolean, context: Context): Boolean {
        if (newState) {
            showComposeDialog(context) {
                AlertDialogContent(
                    title = { Text(text = "警告") },
                    text = { Text(text = "此功能可能导致账号异常, 确定要启用吗?") },
                    confirmButton = {
                        Button(onClick = {
                            applyToggle(true)
                            onDismiss()
                        }) { Text("确定") }
                    },
                    dismissButton = { TextButton(onDismiss) { Text("取消") } }
                )
            }
            return false
        }

        return true
    }
}
