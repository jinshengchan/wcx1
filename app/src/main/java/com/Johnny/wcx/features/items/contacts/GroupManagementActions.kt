package com.Johnny.wcx.features.items.contacts

import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.core.WeGroupApi
import com.Johnny.wcx.preferences.WePrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest

internal object GroupManagementActions {
    private val pending = mutableSetOf<Triple<String, String, String>>()

    internal fun roster(account: String, group: String): Set<String> = try {
        check(groupAutomationAllowed(account, group) && WeDatabaseApi.currentAiAccount() == account)
        val members = WeDatabaseApi.rawQuery(
            "SELECT memberlist FROM chatroom WHERE chatroomname = ?", arrayOf(group),
        ).use { cursor ->
            if (!cursor.moveToFirst()) emptySet()
            else cursor.getString(0).orEmpty().split(';').filter(String::isNotBlank).toSet()
        }
        check(groupAutomationAllowed(account, group) && WeDatabaseApi.currentAiAccount() == account)
        members
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptySet()
    }

    suspend fun remove(
        account: String, group: String, member: String, permitted: () -> Boolean, authorized: () -> Boolean,
    ): GroupRemovalResult {
        val key = Triple(account, group, member)
        if (!synchronized(pending) { pending.add(key) }) return GroupRemovalResult.DUPLICATE
        return try {
            verifyGroupRemoval(account, member, permitted, { roster(account, group) }, authorized,
                submit = { WeGroupApi.submitMemberRemoval(group, listOf(member)) },
                waitForUpdate = { delay(1_000L) })
        } finally {
            synchronized(pending) { pending.remove(key) }
        }
    }
}

/** No message text, matched keywords, display names or raw IDs in the history. */
internal object GroupManagementHistory {
    private const val LIMIT = 300
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    data class Entry(val time: Long, val room: String, val member: String, val action: String, val result: String)

    private fun digest(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).take(12).joinToString("") { "%02x".format(it) }

    private fun key(account: String) = "group_manage_history:" + digest(account)
    fun roomKey(account: String, group: String) = digest("$account|$group")

    private fun read(account: String) = json.decodeFromString<List<Entry>>(WePrefs.getStringOrDef(key(account), "[]"))

    @Synchronized
    fun append(account: String, group: String, member: String, action: String, result: String) {
        // A storage error must not interrupt a running moderation handler.
        runCatching {
            if (!groupAutomationAllowed(account, group)) return
            val record = Entry(System.currentTimeMillis(), roomKey(account, group),
                digest("$account|$group|$member").take(8), action.take(60), result.take(80))
            WePrefs.putString(key(account), json.encodeToString(listOf(record) + read(account).take(LIMIT - 1)))
        }
    }

    @Synchronized
    fun recent(account: String, rooms: Set<String>) = read(account).filter { it.room in rooms }.take(LIMIT)

    @Synchronized
    fun clear(account: String, rooms: Set<String>) {
        WePrefs.putString(key(account), json.encodeToString(read(account).filterNot { it.room in rooms }))
    }
}
