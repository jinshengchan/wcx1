// Adapted from AARCNoa/zhiyou v1.2. SPDX-License-Identifier: GPL-3.0-only
package com.Johnny.wcx.features.items.notifications

import android.content.ContentValues
import android.content.Context
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.Johnny.wcx.constants.PackageNames
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseListenerApi
import com.Johnny.wcx.features.api.core.models.MessageInfo
import com.Johnny.wcx.features.api.ui.WeConversationListViewApi
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.utils.HostInfo
import com.Johnny.wcx.utils.TargetProcesses
import com.Johnny.wcx.utils.collections.LruCache
import com.Johnny.wcx.utils.strings.isGroupChatWxId
import dev.ujhhgtg.reflekt.reflekt

@Feature(
    name = "屏蔽@全体成员提醒",
    categories = ["通知"],
    description = "隐藏群聊的全体提醒通知和会话列表专用标记，保留群消息及单独 @我",
)
object BlockAllMentionNotifications : SwitchFeature(), WeDatabaseListenerApi.IInsertListener {
    private const val NOTIFY_ALL = "notify@all"
    private const val NOTIFICATION_WINDOW_MS = 3_000L
    private val conversationLabel = Regex("^\\[(?:@所有人|@全体成员|@全体)\\]\\s*")
    private val atUserList = Regex(
        """<atuserlist[^>]*>\s*(?:<!\[CDATA\[)?([^<]*?)(?:]]>)?\s*</atuserlist>""",
        RegexOption.IGNORE_CASE,
    )
    private data class RecentMention(val body: String, val account: String, val at: Long)
    private val recentMentions = LruCache<String, RecentMention>(maxLimit = 32)
    private val conversationListener = WeConversationListViewApi.IBindViewListener { _, row, conversation, _ ->
        val talker = conversation.reflekt().firstFieldOrNull { name = "field_username"; superclass() }
            ?.get() as? String
        if (configuredEnabled && talker?.isGroupChatWxId == true) removeGroupLabel(row)
    }

    override fun onEnable() {
        WeDatabaseListenerApi.addListener(this)
        WeConversationListViewApi.addListener(conversationListener)
        WeConversationListViewApi.refresh()
    }

    override fun onDisable() {
        WeDatabaseListenerApi.removeListener(this)
        WeConversationListViewApi.removeListener(conversationListener)
        recentMentions.clear()
        WeConversationListViewApi.refresh()
    }

    override fun onInsert(table: String, values: ContentValues) {
        if (table != "message" || !configuredEnabled) return
        val talker = values.getAsString("talker")?.takeIf { it.isGroupChatWxId } ?: return
        recentMentions.remove(talker)
        if (values.getAsInteger("isSend") != 0 || values.getAsByteArray("lvbuffer")?.isNotEmpty() != true) return
        val account = WeApi.selfWxId
        val message = runCatching {
            val info = MessageInfo.fromContentValues(values)
            if (shouldSuppress(info.mentionedUsers.toSet(), account)) info.actualContent else null
        }.getOrNull() ?: return
        if (message.isNotBlank()) recentMentions[talker] = RecentMention(message, account, SystemClock.elapsedRealtime())
    }

    internal fun suppressOrdinary(talker: String, body: String?): Boolean {
        if (!configuredEnabled || body == null || !talker.isGroupChatWxId) return false
        val match = recentMentions[talker] ?: return false
        return match.account == WeApi.selfWxId && SystemClock.elapsedRealtime() - match.at <= NOTIFICATION_WINDOW_MS &&
            (body == match.body || body.substringAfter(":\n") == match.body)
    }

    internal fun suppressLightPush(talker: String, source: Any?): Boolean {
        if (!configuredEnabled || !talker.isGroupChatWxId) return false
        val tokens = mutableSetOf<String>()
        collectMentionTokens(source, tokens, depth = 0)
        return shouldSuppress(tokens, currentAccount())
    }

    private fun currentAccount(): String {
        if (TargetProcesses.isInMain) return WeApi.selfWxId
        // RuntimeConfig.mmPrefs is only initialized in the main process.
        return HostInfo.application
            .getSharedPreferences("${PackageNames.WECHAT}_preferences", Context.MODE_PRIVATE)
            .getString("login_weixin_username", "").orEmpty()
    }

    private fun shouldSuppress(tokens: Set<String>, account: String): Boolean {
        val mentions = tokens.map(String::trim).filter(String::isNotEmpty).toSet()
        if (NOTIFY_ALL !in mentions) return false
        return if (account.isBlank()) mentions.size == 1 else account !in mentions
    }

    private fun collectMentionTokens(source: Any?, tokens: MutableSet<String>, depth: Int) {
        if (source !is Map<*, *> || depth > 4) return
        for ((key, value) in source) {
            val field = (key as? String)?.substringAfterLast('.') ?: continue
            when {
                field.equals("atuserlist", true) && value is CharSequence -> tokens.addAll(value.split(','))
                field.equals("msgsource", true) && value is CharSequence ->
                    atUserList.findAll(value).forEach { tokens.addAll(it.groupValues[1].split(',')) }
                value is Map<*, *> -> collectMentionTokens(value, tokens, depth + 1)
            }
        }
    }

    private fun removeGroupLabel(view: View) {
        if (view is TextView) {
            val text = view.text ?: return
            val match = conversationLabel.find(text) ?: return
            view.text = SpannableStringBuilder(text).delete(0, match.value.length)
        } else if (view is ViewGroup) {
            for (index in 0 until view.childCount) removeGroupLabel(view.getChildAt(index))
        }
    }
}
