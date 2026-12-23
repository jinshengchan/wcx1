package com.Johnny.wcx.features.api.core

import android.annotation.SuppressLint
import android.database.Cursor
import android.os.SystemClock
import com.tencent.wcdb.database.SQLiteDatabase
import dev.ujhhgtg.reflekt.reflekt
import com.Johnny.wcx.dexkit.abc.IResolveDex
import com.Johnny.wcx.dexkit.dsl.dexClass
import com.Johnny.wcx.dexkit.dsl.dexMethod
import com.Johnny.wcx.features.api.core.models.SelfProfileField
import com.Johnny.wcx.features.api.core.models.WeContact
import com.Johnny.wcx.features.api.core.models.WeGroup
import com.Johnny.wcx.features.api.core.models.WeMessage
import com.Johnny.wcx.features.api.core.models.WeOfficialAccount
import com.Johnny.wcx.features.api.net.models.protobuf.ChatRoomDataProto
import com.Johnny.wcx.features.core.ApiFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.runOnUiThread
import com.Johnny.wcx.utils.strings.isGroupChatWxId
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier

@OptIn(ExperimentalSerializationApi::class)
@SuppressLint("DiscouragedApi")
@Feature(name = "数据库服务", categories = ["API"], description = "提供数据库直接查询能力")
object WeDatabaseApi : ApiFeature(), IResolveDex {

    private val classMmKernel by dexClass {
        matcher {
            usingEqStrings("MicroMsg.MMKernel", "Kernel not null, has initialized.")
        }
    }
    private val methodGetStorage by dexMethod {
        matcher {
            declaredClass(classMmKernel.clazz)
            modifiers = Modifier.PUBLIC or Modifier.STATIC
            paramCount = 0
            // 返回类型必须是 CoreStorage，否则会误中 MMKernel 的单例 getter。
            // 8.0.80 实测：zp0.j1 里 j()=getInstance()（返回 MMKernel 自身）、x()=getCoreStorage()（返回 zp0.b0=CoreStorage），
            // 两者都满足 public+static+无参，仅靠 "Kernel not initialized by MMApplication!" 会命中 j()，
            // 导致 storageObj 是 MMKernel，随后 initializeDatabase 在其上找不到 SqliteDB 字段而整条「数据库服务」装挂。
            returnType = classCoreStorage.clazz.name
            usingStrings("Kernel not initialized by MMApplication!")
        }
    }
    private val classCoreStorage by dexClass {
        matcher {
            usingEqStrings(
                "MMKernel.CoreStorage",
                "CheckData path[%s] blocksize:%s blockcount:%s availcount:%s"
            )
        }
    }
    private val classConfigStorage by dexClass {
        searchPackages("com.tencent.mm.storage")
        matcher {
            usingEqStrings("MicroMsg.ConfigStorage", "shouldProcessEvent db is close :%s")
        }
    }
    private val classSqliteDbWrapper by dexClass(allowFailure = true) {
        matcher {
            usingEqStrings("MicroMsg.SqliteDB", "sql is null ")
        }
    }

    private data class DatabaseBinding(
        val storage: WeakReference<Any>,
        val account: String,
        val database: SQLiteDatabase,
    )

    @Volatile private var databaseBinding: DatabaseBinding? = null
    private var lastStorageAttempt: WeakReference<Any>? = null
    private var lastAccountAttempt: String? = null
    private var lastAttemptAt = 0L
    private val messageDbReadProbe = MessageDbReadProbe(3_000L)

    private fun currentBinding(): DatabaseBinding? {
        val binding = databaseBinding ?: return null
        val account = WeApi.selfWxId
        return binding.takeIf { account.isEmpty() || it.account == account }
    }

    val db: SQLiteDatabase
        get() = currentBinding()?.database ?: error("微信消息库尚未就绪")

    val isReady: Boolean get() = currentBinding() != null

    private const val AI_MESSAGE_WINDOW = "talker = ? AND createTime >= ? AND createTime < ?"
    private const val AI_MESSAGE_COLUMNS = "msgId, msgSvrId, talker, content, type, createTime, isSend"
    @Volatile private var aiTimeScale: Pair<SQLiteDatabase, Long>? = null

    /** Only trust a database whose userinfo belongs to the current WeChat account. */
    fun currentAiAccount(): String? = runCatching {
        val account = WeApi.selfWxId.takeIf { it.isNotBlank() } ?: return null
        val database = bindingForRead(account)?.database ?: return null
        account.takeIf { ownsAiDatabase(database, it) && db === database && WeApi.selfWxId == it }
    }.getOrNull()

    private fun ownsAiDatabase(database: SQLiteDatabase, account: String): Boolean =
        readDatabaseAccount(database) == account

    private fun readDatabaseAccount(database: SQLiteDatabase): String? =
        database.rawQuery("SELECT value FROM userinfo WHERE id = 2", null).use { cursor ->
            if (cursor != null && cursor.moveToFirst()) cursor.getString(0) else null
        }

    private inline fun <T> readAiDatabase(expectedAccount: String?, read: (SQLiteDatabase) -> T): T {
        val account = expectedAccount ?: WeApi.selfWxId
        val database = bindingForRead(account)?.database ?: error("当前微信账号的消息库尚未就绪")
        check(ownsAiDatabase(database, account)) { "当前微信账号的消息库尚未就绪" }
        return read(database).also {
            check(db === database && WeApi.selfWxId == account && ownsAiDatabase(database, account)) {
                "微信账号已切换"
            }
        }
    }

    private fun aiMessageTimeScale(database: SQLiteDatabase): Long {
        aiTimeScale?.let { if (it.first === database) return it.second }
        val latest = database.rawQuery("SELECT MAX(createTime) FROM message", null).use { cursor ->
            if (cursor != null && cursor.moveToFirst()) cursor.getLong(0) else 0L
        }
        val scale = if (latest > 10_000_000_000L) 1000L else 1L
        if (latest > 0L) aiTimeScale = database to scale
        return scale
    }

    // ==== 供 h.Hchat 脚本子系统兜底使用 ====
    // Hchat 侧在微信 8.0.79 上 resolveDatabaseApi() 解析不到 CoreStorage / SqliteDB wrapper，
    // 导致脚本数据库、消息变更监听整体不可用。这里复用 WCX 侧已验证的解析结果作为兜底。

    /** MMKernel 上的 CoreStorage 实例；解析失败返回 null。 */
    @JvmStatic
    fun hchatCoreStorage(): Any? = runCatching { coreStorage }.getOrNull()

    /** 微信 SqliteDB wrapper 类；解析失败返回 null。 */
    @JvmStatic
    fun hchatSqliteDbWrapperClass(): Class<*>? = runCatching { classSqliteDbWrapper.clazz }.getOrNull()

    /** 已初始化的 SQLiteDatabase；未就绪返回 null。 */
    @JvmStatic
    fun hchatDatabase(): SQLiteDatabase? = currentBinding()?.database

    private const val TAG = "WeDatabaseApi"

    val coreStorage by lazy {
        classMmKernel.reflekt()
            .firstMethod {
                parameterCount = 0
                returnType = classCoreStorage.clazz
            }
            .invokeStatic()!!
    }

    val configStorage by lazy {
        coreStorage.reflekt()
            .firstMethod {
                parameterCount = 0
                returnType = classConfigStorage.clazz
            }
            .invoke()!!
    }

    fun getSelfProfileField(field: SelfProfileField, defValue: Any? = null): Any? =
        runCatching {
            configStorage.reflekt()
                .firstMethod {
                    parameters(Int::class, Any::class)
                    returnType = Any::class
                }
                .invoke(field.code, defValue)
        }.getOrElse {
            WeLogger.w(TAG, "getSelfProfileField failed for ${field.name}", it)
            defValue
        }

    private object SqlStatements {
        // 基础字段 - 联系人查询常用字段
        const val CONTACT_FIELDS = """
            r.username, r.alias, r.conRemark, r.nickname,
            r.pyInitial, r.quanPin, r.encryptUsername, i.reserved2 AS avatarUrl
        """

        // 基础字段 - 群聊查询常用字段
        const val GROUP_FIELDS =
            "r.username, r.nickname, r.conRemark, r.pyInitial, r.quanPin, i.reserved2 AS avatarUrl"

        // 基础字段 - 公众号查询常用字段
        const val OFFICIAL_ACCOUNT_FIELDS =
            "r.username, r.alias, r.nickname, i.reserved2 AS avatarUrl"

        // 基础 JOIN 语句
        const val LEFT_JOIN_IMG_FLAG = "LEFT JOIN img_flag i ON r.username = i.username"

        // =========================================
        // 联系人查询
        // =========================================

        /** 所有账号 */
        val CONTACTS = """
            SELECT $CONTACT_FIELDS, r.type
            FROM rcontact r
            $LEFT_JOIN_IMG_FLAG
        """.trimIndent()

        /** 好友列表（排除群聊和公众号和系统账号和自己和假好友） */
        val FRIENDS = """
            SELECT $CONTACT_FIELDS, r.type
            FROM rcontact r
            $LEFT_JOIN_IMG_FLAG
            WHERE
                (
                    r.encryptUsername != '' -- 是真好友
                    OR
                    r.username = (SELECT value FROM userinfo WHERE id = 2) -- 是我自己
                )
                AND r.verifyFlag = 0
                AND (r.type & 1) != 0
                AND (r.type & 8) = 0
                AND (r.type & 32) = 0
                AND r.username NOT LIKE '%chatroom'
        """.trimIndent()

        /** 查询单个好友（包含微信内部id或自定义微信号alias匹配） */
        fun friend(wxid: String) = """
            SELECT $CONTACT_FIELDS, r.type
            FROM rcontact r
            $LEFT_JOIN_IMG_FLAG
            WHERE
                (r.username = '$wxid' OR r.alias = '$wxid')
                AND (
                    r.encryptUsername != '' -- 是真好友
                    OR
                    r.username = (SELECT value FROM userinfo WHERE id = 2) -- 是我自己
                )
                AND r.verifyFlag = 0
                AND (r.type & 1) != 0
                AND (r.type & 8) = 0
                AND (r.type & 32) = 0
                AND r.username NOT LIKE '%chatroom'
        """.trimIndent()

        /** 按消息量降序获取好友及消息数 */
        fun friendsOrderedByMessageCount(limit: Int) = """
            SELECT COUNT(*) AS msg_count, $CONTACT_FIELDS, r.type
            FROM rcontact r
            $LEFT_JOIN_IMG_FLAG
            JOIN message m ON r.username = m.talker
            WHERE
                (
                    r.encryptUsername != '' -- 是真好友
                    OR
                    r.username = (SELECT value FROM userinfo WHERE id = 2) -- 是我自己
                )
                AND r.verifyFlag = 0
                AND (r.type & 1) != 0
                AND (r.type & 8) = 0
                AND (r.type & 32) = 0
                AND r.username NOT LIKE '%chatroom'
            GROUP BY r.username
            ORDER BY msg_count DESC
            LIMIT $limit
        """.trimIndent()

        // =========================================
        // 群聊查询
        // =========================================

        /** 所有群聊 */
        val GROUPS = """
            SELECT $GROUP_FIELDS
            FROM rcontact r
            $LEFT_JOIN_IMG_FLAG
            WHERE r.username LIKE '%@chatroom'
        """.trimIndent()

        /** 单个群聊 */
        fun group(wxId: String) = """
            SELECT $GROUP_FIELDS
            FROM rcontact r
            $LEFT_JOIN_IMG_FLAG
            WHERE r.username = '$wxId'
        """.trimIndent()

        /** 获取群成员列表 */
        fun groupMembers(idsStr: String) = """
            SELECT $CONTACT_FIELDS
            FROM rcontact r
            $LEFT_JOIN_IMG_FLAG
            WHERE r.username IN ($idsStr)
        """.trimIndent()

        // =========================================
        // 公众号查询
        // =========================================

        /** 所有公众号 */
        val OFFICIAL_LIST = """
            SELECT $OFFICIAL_ACCOUNT_FIELDS
            FROM rcontact r
            $LEFT_JOIN_IMG_FLAG
            WHERE r.username LIKE 'gh_%'
        """.trimIndent()

        // =========================================
        // 消息查询
        // =========================================

        /** 分页获取消息 */
        fun messages(wxid: String, limit: Int, offset: Int) = """
            SELECT msgId, msgSvrId, talker, content, type, createTime, isSend
            FROM message
            WHERE talker='$wxid'
            ORDER BY createTime DESC
            LIMIT $limit OFFSET $offset
        """.trimIndent()

        /**
         * 获取指定会话中特定发送者的消息
         * 支持群聊（通过 content 匹配对方，或通过 isSend 匹配自己）与单聊
         */
        fun messagesFromSender(convId: String, senderId: String, limit: Int, offset: Int) = """
            SELECT msgId, talker, content, type, createTime, isSend
            FROM message
            WHERE talker = '$convId'
              AND (
                  -- 情况 A: 群聊中其他人的消息，内容开头为 'senderId:'
                  (isSend = 0 AND (content LIKE '$senderId:%' OR content LIKE '$senderId:%'))
                  OR
                  -- 情况 B: 自己发送的消息，且请求的 senderId 就是我自己
                  (isSend = 1 AND '$senderId' = (SELECT value FROM userinfo WHERE id = 2))
                  OR
                  -- 情况 C: 单聊，且会话 ID 本身就是发送者 ID
                  ('$convId' = '$senderId')
              )
            ORDER BY createTime DESC
            LIMIT $limit OFFSET $offset
        """.trimIndent()

        /**
         * 获取指定会话中特定发送者的消息
         * 支持群聊（通过 content 匹配对方，或通过 isSend 匹配自己）与单聊
         */
        fun messagesFromSender(convId: String, senderId: String) = """
            SELECT msgId, msgSvrId, talker, content, type, createTime, isSend
            FROM message
            WHERE talker = '$convId'
              AND (
                  -- 情况 A: 群聊中其他人的消息，内容开头为 'senderId:'
                  (isSend = 0 AND (content LIKE '$senderId:%' OR content LIKE '$senderId:%'))
                  OR
                  -- 情况 B: 自己发送的消息，且请求的 senderId 就是我自己
                  (isSend = 1 AND '$senderId' = (SELECT value FROM userinfo WHERE id = 2))
                  OR
                  -- 情况 C: 单聊，且会话 ID 本身就是发送者 ID
                  ('$convId' = '$senderId')
              )
            ORDER BY createTime DESC
        """.trimIndent()

        // =========================================
        // 头像查询
        // =========================================

        /** 每个会话最近一条消息的时间 */
        val LAST_MESSAGE_TIMES = """
            SELECT talker, MAX(createTime) AS lastTime
            FROM message
            GROUP BY talker
        """.trimIndent()

        /** 获取头像 URL */
        fun avatar(wxid: String) = """
            SELECT i.reserved2 AS avatarUrl
            FROM img_flag i
            WHERE i.username = '$wxid'
        """.trimIndent()

        /** 获取群聊成员列表字符串 */
        const val GROUP_MEMBERS = "SELECT memberlist FROM chatroom WHERE chatroomname = '%s'"
    }

    override fun onEnable() {
        // 8.0.80 实测：MMKernel(zp0.j1) 里同时存在多个「public static 无参」方法——
        //   j() = getInstance()，返回 MMKernel 自身
        //   x() = getCoreStorage()，返回 CoreStorage(zp0.b0)
        // DexKit 的 method matcher 在这两个候选上无法稳定区分（线上日志出现
        // "CoreStorage(com.tencent.mm.ui.LauncherUI)" 说明 hook 落到了错误方法上），
        // 因此改为直接用反射按「无参 + 静态 + 返回 CoreStorage」定位目标方法再 hook。
        val storageClass = runCatching { classCoreStorage.clazz }.getOrNull()
        val reflected = runCatching {
            classMmKernel.clazz.declaredMethods.filter {
                Modifier.isStatic(it.modifiers) && it.parameterCount == 0 &&
                    it.returnType == storageClass
            }
        }.getOrDefault(emptyList())
        val cached = runCatching { methodGetStorage.method }.getOrNull()
        val targets = (reflected + listOfNotNull(cached)).filter {
            storageClass != null && it.returnType == storageClass &&
                Modifier.isStatic(it.modifiers) && it.parameterCount == 0
        }.distinct()
        targets.forEach { target ->
            WeLogger.i(TAG, "hook getCoreStorage -> ${target.declaringClass.name}#${target.name}")
            target.hookAfter {
                initializeDatabase(result ?: return@hookAfter)
            }
        }
        if (targets.isEmpty()) WeLogger.w(TAG, "CoreStorage getter unavailable; database initialization pending")
    }

    @Synchronized
    private fun initializeDatabase(storageObj: Any) {
        val previous = databaseBinding
        val account = WeApi.selfWxId.ifEmpty { previous?.account.orEmpty() }
        if (previous != null && previous.storage.get() === storageObj && previous.account == account) return

        val now = SystemClock.elapsedRealtime()
        if (lastStorageAttempt?.get() === storageObj && lastAccountAttempt == account &&
            now - lastAttemptAt < 3_000L
        ) return
        lastStorageAttempt = WeakReference(storageObj)
        lastAccountAttempt = account
        lastAttemptAt = now

        val binding = findMessageDatabase(storageObj, account)
        if (binding == null) {
            WeLogger.w(TAG, "No ready message database found in CoreStorage")
            return
        }
        if (WeApi.selfWxId.let { it.isNotEmpty() && it != binding.account }) return
        databaseBinding = binding
        if (previous?.database !== binding.database || previous?.account != binding.account) {
            aiTimeScale = null
            if (previous != null) runOnUiThread {
                if (currentBinding() === binding) databaseSwitchListener?.invoke()
            }
        }
        WeLogger.i(TAG, "Message database ready")
    }

    private fun findMessageDatabase(storageObj: Any, account: String): DatabaseBinding? {
        val databaseType = SQLiteDatabase::class.java
        val wrapperClass = runCatching { classSqliteDbWrapper.clazz }.getOrNull()
        fun isKnownWrapper(type: Class<*>) =
            wrapperClass != null && (type == wrapperClass || type in wrapperClass.interfaces)

        val fields = storageObj.reflekt().fields {
            type { fieldType ->
                fieldType == databaseType || isKnownWrapper(fieldType) ||
                    fieldType.methods.any { it.parameterCount == 0 && it.returnType == databaseType } ||
                    fieldType.declaredMethods.any { it.parameterCount == 0 && it.returnType == databaseType }
            }
        }.filterNot { Modifier.isStatic(it.self.modifiers) }
            .sortedByDescending { isKnownWrapper(it.self.type) }

        for (field in fields) {
            val wrapper = runCatching { field.get() }.getOrNull() ?: continue
            val databases = if (wrapper is SQLiteDatabase) sequenceOf(wrapper) else {
                wrapper.reflekt().methods {
                    superclass()
                    parameterCount = 0
                    returnType = databaseType
                }.asSequence().filterNot { Modifier.isStatic(it.self.modifiers) }
                    .mapNotNull { runCatching { it.invoke() as? SQLiteDatabase }.getOrNull() }
            }
            for (database in databases) {
                val owner = runCatching {
                    val owner = readDatabaseAccount(database)?.takeIf { it.isNotBlank() }
                        ?: return@runCatching null
                    if (account.isNotEmpty() && owner != account) return@runCatching null
                    database.rawQuery("SELECT type FROM message LIMIT 0", null).use { it.moveToFirst() }
                    owner
                }.getOrNull() ?: continue
                return DatabaseBinding(WeakReference(storageObj), owner, database)
            }
        }
        return null
    }

    /**
     * If the host obtained CoreStorage before our hook was registered, try the same validated
     * getter on the first read. Never try an ambiguous getter or query for a signed-out account.
     * Do not hold the probe monitor while invoking the getter: its hook may bind synchronously.
     */
    private fun bindingForRead(account: String): DatabaseBinding? {
        if (account.isBlank() || WeApi.selfWxId != account) return null
        currentBinding()?.takeIf { it.account == account }?.let { return it }
        if (messageDbReadProbe.begin(account, SystemClock.elapsedRealtime())) {
            try {
                val storage = runCatching {
                    val storageClass = classCoreStorage.clazz
                    fun matches(method: java.lang.reflect.Method) =
                        method.declaringClass == classMmKernel.clazz &&
                            Modifier.isStatic(method.modifiers) && method.parameterCount == 0 &&
                            method.returnType == storageClass
                    val getter = runCatching { methodGetStorage.method }.getOrNull()?.takeIf(::matches)
                        ?: classMmKernel.clazz.declaredMethods.singleOrNull(::matches)
                    getter?.let { method ->
                        method.isAccessible = true
                        method.invoke(null)?.takeIf(storageClass::isInstance)
                    }
                }.getOrNull()
                if (storage != null && WeApi.selfWxId == account) initializeDatabase(storage)
            } finally {
                messageDbReadProbe.end()
            }
        }
        return currentBinding()?.takeIf { it.account == account && WeApi.selfWxId == account }
    }

    @Suppress("NOTHING_TO_INLINE")
    inline fun rawQuery(sql: String, args: Array<Any>? = null): Cursor = db.rawQuery(sql, args)

    @Suppress("NOTHING_TO_INLINE")
    inline fun delete(table: String, conditions: String, args: Array<String>? = null): Int = db.delete(table, conditions, args)

    fun executeQuery(statement: String, args: Array<Any>? = null): List<Map<String, Any?>> {
        val result = mutableListOf<Map<String, Any?>>()

        var cursor: Cursor? = null
        try {
            val account = WeApi.selfWxId
            val binding = currentBinding() ?: bindingForRead(account) ?: return emptyList()
            cursor = binding.database.rawQuery(statement, args)
            if (cursor != null && cursor.moveToFirst()) {
                val columnNames = cursor.columnNames
                do {
                    val row = HashMap<String, Any?>()
                    for (i in columnNames.indices) {
                        val type = cursor.getType(i)
                        row[columnNames[i]] = when (type) {
                            Cursor.FIELD_TYPE_NULL -> ""
                            Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                            Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(i)
                            Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(i)
                            else -> cursor.getString(i)
                        }
                    }
                    result.add(row)
                } while (cursor.moveToNext())
            }
        } catch (e: Exception) {
            WeLogger.e(TAG, "sql query failed", e)
        } finally {
            cursor?.close()
        }
        return result
    }

    @Suppress("NOTHING_TO_INLINE")
    inline fun execStatement(statement: String, args: Array<Any>? = null) = db.execSQL(statement, args)

    /**
     * 获取【全部联系人】
     * 返回所有账号
     */
    fun getContacts(): List<WeContact> {
        return mapToContacts(executeQuery(SqlStatements.CONTACTS))
    }

    /**
     * 获取【好友】
     */
    fun getFriends(): List<WeContact> {
        return mapToContacts(executeQuery(SqlStatements.FRIENDS))
    }

    /**
     * 获取单条【好友】
     * @param wxId 微信原始 ID (wxid_xxx) 或 用户自定义微信号 (alias)
     * @return 匹配到的 WeContact 对象，若未找到或非好友则返回 null
     */
    fun getFriend(wxId: String): WeContact? {
        if (wxId.isEmpty()) return null
        try {
            val escapedWxid = wxId.replace("'", "''")
            val result = executeQuery(SqlStatements.friend(escapedWxid))

            if (result.isEmpty()) return null

            return mapToContacts(result).firstOrNull()
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to get friend details; wxid=$wxId", e)
            return null
        }
    }

    /**
     * 获取按聊天消息总数降序排列的好友列表
     * * @param limit 返回的最大结果数量限制
     * @return 包含 WeContact 到 消息总数 映射的 Map（保持降序排列）
     */
    fun getFriendsOrderedByMessageCount(limit: Int): Map<WeContact, Int> {
        if (limit <= 0) return emptyMap()
        try {
            val result = executeQuery(SqlStatements.friendsOrderedByMessageCount(limit))
            if (result.isEmpty()) return emptyMap()

            val contacts = mapToContacts(result)

            // 使用 mapIndexed 组合并转换为 Map，Kotlin 的 toMap() 会默认保留原本的降序遍历顺序
            return result.mapIndexed { index, row ->
                contacts[index] to row.int("msg_count")
            }.toMap()
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to get friends ordered by message count; limit=$limit", e)
            return emptyMap()
        }
    }

    /**
     * 获取单个群聊
     * @param wxId 群聊 wxId（xxx@chatroom）
     * @return WeGroup 对象，若未找到则返回 null
     */
    fun getGroup(wxId: String): WeGroup? {
        if (wxId.isEmpty() || !wxId.isGroupChatWxId) return null
        try {
            val escapedWxid = wxId.replace("'", "''")
            val result = executeQuery(SqlStatements.group(escapedWxid))

            if (result.isEmpty()) return null

            val row = result[0]
            return WeGroup(
                wxId = row.str("username"),
                nickname = row.str("nickname"),
                nicknameShortPinyin = row.str("pyInitial"),
                nicknamePinyin = row.str("quanPin"),
                avatarUrl = row.str("avatarUrl"),
                remarkName = row.str("conRemark")
            )
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to get group; wxid=$wxId", e)
            return null
        }
    }

    fun getDisplayName(convId: String): String {
        if (convId.isEmpty()) error("convId is empty")
        try {
            val isGroup = convId.isGroupChatWxId
            val sql = if (isGroup) {
                "SELECT r.nickname FROM rcontact r WHERE r.username = ?"
            } else {
                "SELECT r.conRemark, r.nickname FROM rcontact r WHERE r.username = ?"
            }
            val result = executeQuery(sql, arrayOf<Any>(convId))
            if (result.isEmpty()) return convId

            val row = result[0]
            return if (isGroup) {
                val nickname = row.str("nickname")
                nickname.ifEmpty { convId }
            } else {
                val conRemark = row.str("conRemark")
                val nickname = row.str("nickname")
                conRemark.ifEmpty { nickname.ifEmpty { convId } }
            }
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to get display name; wxid=$convId", e)
            return convId
        }
    }

    /**
     * 获取【群聊】
     */
    fun getGroups(): List<WeGroup> {
        return executeQuery(SqlStatements.GROUPS).map { row ->
            WeGroup(
                wxId = row.str("username"),
                nickname = row.str("nickname"),
                nicknameShortPinyin = row.str("pyInitial"),
                nicknamePinyin = row.str("quanPin"),
                avatarUrl = row.str("avatarUrl"),
                remarkName = row.str("conRemark")
            )
        }
    }

    /**
     * 获取指定群聊的成员列表
     * @param groupId 群聊ID
     */
    fun getGroupMembers(groupId: String): List<WeContact> {
        if (!groupId.isGroupChatWxId) return emptyList()

        val roomSql = SqlStatements.GROUP_MEMBERS.format(groupId)
        val roomResult = executeQuery(roomSql)

        if (roomResult.isEmpty()) {
            WeLogger.w(TAG, "failed to get group info for $groupId")
            return emptyList()
        }

        val memberListStr = roomResult[0].str("memberlist")
        if (memberListStr.isEmpty()) return emptyList()

        val members = memberListStr.split(";").filter { it.isNotEmpty() }
        if (members.isEmpty()) return emptyList()

        val idsStr = members.joinToString(",") { "'$it'" }

        return mapToContacts(executeQuery(SqlStatements.groupMembers(idsStr)))
    }

    /**
     * 获取群成员在群中的群昵称（群备注）
     * 数据来自 chatroom.roomdata protobuf，没有设置群昵称时返回空字符串
     * @param groupId 群聊 wxId（xxx@chatroom）
     * @param memberId 成员 wxId
     * @return 群昵称，未设置时返回空字符串
     */
    fun getGroupMemberDisplayName(groupId: String, memberId: String): String {
        if (!groupId.isGroupChatWxId || memberId.isEmpty()) return ""
        try {
            val cursor = db.rawQuery(
                "SELECT roomdata FROM chatroom WHERE chatroomname = ?",
                arrayOf(groupId)
            )
            cursor.use { cursor ->
                if (cursor != null && cursor.moveToFirst()) {
                    val blob = cursor.getBlob(0) ?: return ""
                    val data = ProtoBuf.decodeFromByteArray<ChatRoomDataProto>(blob)
                    return data.members.firstOrNull { it.wxId == memberId }?.displayName ?: ""
                }
            }
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to get group member display name; groupId=$groupId, memberId=$memberId", e)
        }
        return ""
    }

    /** Read the room data once for all messages in a digest. */
    fun getGroupMemberDisplayNames(groupId: String, account: String? = null): Map<String, String> {
        if (!groupId.isGroupChatWxId) return emptyMap()
        return readAiDatabase(account) { database ->
            database.rawQuery("SELECT roomdata FROM chatroom WHERE chatroomname = ?", arrayOf(groupId)).use { cursor ->
                val blob = if (cursor != null && cursor.moveToFirst()) cursor.getBlob(0) else null
                val members = blob?.let { runCatching { ProtoBuf.decodeFromByteArray<ChatRoomDataProto>(it) }.getOrNull() }
                    ?.members.orEmpty()
                members.filter { it.displayName.isNotBlank() }.associate { it.wxId to it.displayName }
            }
        }
    }

    /**
     * 获取邀请指定群成员进群的邀请者 wxId
     * 数据来自 chatroom.roomdata protobuf，群主或无邀请者信息时返回空字符串
     * @param groupId 群聊 wxId（xxx@chatroom）
     * @param memberId 成员 wxId
     * @return 邀请者 wxId，未记录时返回空字符串
     */
    fun getGroupMemberInviter(groupId: String, memberId: String): String {
        if (!groupId.isGroupChatWxId || memberId.isEmpty()) return ""
        try {
            val cursor = db.rawQuery(
                "SELECT roomdata FROM chatroom WHERE chatroomname = ?",
                arrayOf(groupId)
            )
            cursor.use { cursor ->
                if (cursor != null && cursor.moveToFirst()) {
                    val blob = cursor.getBlob(0) ?: return ""
                    val data = ProtoBuf.decodeFromByteArray<ChatRoomDataProto>(blob)
                    return data.members.firstOrNull { it.wxId == memberId }?.inviterWxId ?: ""
                }
            }
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to get group member inviter; groupId=$groupId, memberId=$memberId", e)
        }
        return ""
    }

    /**
     * 获取【公众号】
     */
    fun getOfficialAccounts(): List<WeOfficialAccount> {
        return executeQuery(SqlStatements.OFFICIAL_LIST).map { row ->
            WeOfficialAccount(
                wxId = row.str("username"),
                nickname = row.str("nickname"),
                avatarUrl = row.str("avatarUrl")
            )
        }
    }

    /**
     * 获取【消息】
     */
    fun getMessages(convId: String, pageIndex: Int = 1, pageSize: Int = 20): List<WeMessage> {
        if (convId.isEmpty()) return emptyList()
        val offset = (pageIndex - 1) * pageSize
        return executeQuery(SqlStatements.messages(convId, pageSize, offset)).map { row ->
            WeMessage(
                msgId = row.long("msgId"),
                msgSvrId = row.long("msgSvrId"),
                talker = row.str("talker"),
                content = row.str("content"),
                typeCode = row.int("type"),
                createTime = row.long("createTime"),
                isSend = row.int("isSend")
            )
        }
    }

    /** Time arguments are seconds. The interval includes its start and excludes its end. */
    fun getMessagesBetween(
        convId: String,
        fromSec: Long,
        toSec: Long,
        limit: Int = 800,
        typeCodes: Set<Int>? = null,
        newestFirst: Boolean = false,
        account: String? = null,
    ): List<WeMessage> {
        if (convId.isBlank() || toSec <= fromSec) return emptyList()
        return readAiDatabase(account) { database ->
            val order = if (newestFirst) "DESC" else "ASC"
            val args = aiWindowArgs(database, convId, fromSec, toSec) + limit.coerceIn(1, 200_000)
            val sql = "SELECT $AI_MESSAGE_COLUMNS FROM message WHERE ${aiWindowFilter(typeCodes)} " +
                "ORDER BY createTime $order, msgId $order LIMIT ?"
            database.rawQuery(sql, args).use { cursor ->
                buildList {
                    while (cursor != null && cursor.moveToNext()) {
                        add(WeMessage(
                            msgId = cursor.getLong(0), msgSvrId = cursor.getLong(1),
                            talker = cursor.getString(2).orEmpty(), content = cursor.getString(3).orEmpty(),
                            typeCode = cursor.getInt(4), createTime = cursor.getLong(5), isSend = cursor.getInt(6),
                        ))
                    }
                }
            }
        }
    }

    fun countMessagesBetween(
        convId: String,
        fromSec: Long,
        toSec: Long,
        typeCodes: Set<Int>? = null,
        account: String? = null,
    ): Int {
        if (convId.isBlank() || toSec <= fromSec) return 0
        return readAiDatabase(account) { database ->
            val args = aiWindowArgs(database, convId, fromSec, toSec)
            database.rawQuery("SELECT COUNT(*) FROM message WHERE ${aiWindowFilter(typeCodes)}", args).use { cursor ->
                if (cursor != null && cursor.moveToFirst()) cursor.getInt(0) else 0
            }
        }
    }

    internal fun aiConversationCandidates(account: String, fromSec: Long, unreadOnly: Boolean): List<String> =
        readAiDatabase(account) { database ->
            val unread = if (unreadOnly) "AND (unReadCount > 0 OR unReadMuteCount > 0)" else ""
            val cutoff = fromSec * aiMessageTimeScale(database)
            database.rawQuery(
                "SELECT username FROM rconversation WHERE conversationTime >= ? $unread " +
                    "ORDER BY conversationTime DESC LIMIT 80",
                arrayOf<Any>(cutoff),
            ).use { cursor ->
                buildList {
                    while (cursor != null && cursor.moveToNext()) cursor.getString(0)?.let(::add)
                }
            }
        }

    internal fun findAiText(account: String, keyword: String, sinceSec: Long): List<WeMessage> =
        readAiDatabase(account) { database ->
            database.rawQuery(
                "SELECT $AI_MESSAGE_COLUMNS FROM message WHERE type = 1 AND createTime >= ? " +
                    "AND instr(content, ?) > 0 ORDER BY createTime DESC, msgId DESC LIMIT 50",
                arrayOf<Any>(sinceSec * aiMessageTimeScale(database), keyword),
            ).use { cursor ->
                buildList {
                    while (cursor != null && cursor.moveToNext()) {
                        add(WeMessage(
                            msgId = cursor.getLong(0), msgSvrId = cursor.getLong(1),
                            talker = cursor.getString(2).orEmpty(), content = cursor.getString(3).orEmpty(),
                            typeCode = cursor.getInt(4), createTime = cursor.getLong(5), isSend = cursor.getInt(6),
                        ))
                    }
                }
            }
        }

    private fun aiWindowFilter(typeCodes: Set<Int>?): String = if (typeCodes.isNullOrEmpty()) AI_MESSAGE_WINDOW
    else "$AI_MESSAGE_WINDOW AND type IN (${typeCodes.joinToString(",")})"

    private fun aiWindowArgs(database: SQLiteDatabase, convId: String, fromSec: Long, toSec: Long): Array<Any> {
        val scale = aiMessageTimeScale(database)
        val maxSeconds = Long.MAX_VALUE / scale
        return arrayOf(convId, fromSec.coerceIn(0L, maxSeconds) * scale, toSec.coerceIn(0L, maxSeconds) * scale)
    }

    /**
     * 获取指定会话中特定发送者的【消息】
     * @param convId 会话 ID（单聊为对方 wxid，群聊为 xxx@chatroom）
     * @param senderId 发送者 ID（wxid）
     */
    fun getMessagesFromSender(
        convId: String,
        senderId: String,
    ): List<WeMessage> {
        if (convId.isEmpty() || senderId.isEmpty()) return emptyList()

        try {
            // 防止 SQL 注入转义
            val escapedConvId = convId.replace("'", "''")
            val escapedSenderId = senderId.replace("'", "''")

            val sql = SqlStatements.messagesFromSender(escapedConvId, escapedSenderId)
            return executeQuery(sql).map { row ->
                WeMessage(
                    msgId = row.long("msgId"),
                    msgSvrId = row.long("msgSvrId"),
                    talker = row.str("talker"),
                    content = row.str("content"),
                    typeCode = row.int("type"),
                    createTime = row.long("createTime"),
                    isSend = row.int("isSend")
                )
            }
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to get messages from sender; convId=$convId, senderId=$senderId", e)
            return emptyList()
        }
    }

    /**
     * 获取每个会话最近一条消息的时间
     * @return 会话 wxId 到最近消息时间（毫秒时间戳）的映射
     */
    fun getLastMessageTimes(): Map<String, Long> {
        return try {
            executeQuery(SqlStatements.LAST_MESSAGE_TIMES).associate { row ->
                row.str("talker") to row.long("lastTime")
            }
        } catch (e: Exception) {
            WeLogger.e(TAG, "failed to get last message times", e)
            emptyMap()
        }
    }

    /**
     * 获取头像
     */
    fun getAvatarUrl(wxid: String): String {
        if (wxid.isEmpty()) return ""
        val result = executeQuery(SqlStatements.avatar(wxid))
        return if (result.isNotEmpty()) {
            result[0]["avatarUrl"] as? String ?: ""
        } else {
            ""
        }
    }

    private fun mapToContacts(data: List<Map<String, Any?>>): List<WeContact> {
        return data.map { row ->
            WeContact(
                wxId = row.str("username"),
                nickname = row.str("nickname"),
                customWxId = row.str("alias"),
                remarkName = row.str("conRemark"),
                initialNickname = row.str("pyInitial"),
                nicknamePinyin = row.str("quanPin"),
                avatarUrl = row.str("avatarUrl"),
                encryptedUsername = row.str("encryptUsername"),
                type = row.int("type")
            )
        }
    }

    private fun Map<String, Any?>.str(key: String): String = this[key]?.toString() ?: ""

    private fun Map<String, Any?>.long(key: String): Long {
        return when (val v = this[key]) {
            is Long -> v
            is Int -> v.toLong()
            else -> 0L
        }
    }

    private fun Map<String, Any?>.int(key: String): Int {
        return when (val v = this[key]) {
            is Int -> v
            is Long -> v.toInt()
            else -> 0
        }
    }

    /**
     * 读取群聊成员同步状态（chatroom 表），供 AutoDndAfterJoinGroup 使用。
     * WeKit 同签名；本模块用 executeQuery 实现。
     */
    fun getChatroomSyncState(roomId: String): com.Johnny.wcx.features.api.core.models.ChatroomSyncStateReadResult {
        if (roomId.isEmpty()) return com.Johnny.wcx.features.api.core.models.ChatroomSyncStateReadResult.Unavailable
        return try {
            val rows = executeQuery(
                "SELECT memberlist, chatroomVersion FROM chatroom WHERE chatroomname = ?",
                arrayOf(roomId as Any),
            )
            if (rows.isEmpty()) com.Johnny.wcx.features.api.core.models.ChatroomSyncStateReadResult.MissingRow
            else com.Johnny.wcx.features.api.core.models.ChatroomSyncStateReadResult.Available(
                com.Johnny.wcx.features.api.core.models.WeChatroomSyncState(
                    roomId = roomId,
                    memberIds = rows[0].str("memberlist").split(";").filter { it.isNotEmpty() }.toSet(),
                    memberVersion = rows[0]["chatroomVersion"] as? Int,
                ),
            )
        } catch (e: Exception) {
            WeLogger.w(TAG, "getChatroomSyncState failed; roomId=$roomId", e)
            com.Johnny.wcx.features.api.core.models.ChatroomSyncStateReadResult.Unavailable
        }
    }

    // ── WXPRO 合入兼容层 ─────────────────────────────────────────────────────────
    // ConversationAggregation(WXPRO 版) 调用了本工程此前不存在的两个 API, 这里补最小兼容:
    // - transaction: WXPRO 用 SQLite 事务包裹批量写; 本工程 execStatement 单条语句本身原子,
    //   批量写顺序执行即可(与旧版行为一致), 不引入真实事务。
    @Volatile
    private var databaseSwitchListener: (() -> Unit)? = null

    fun addDatabaseSwitchListener(listener: () -> Unit) {
        databaseSwitchListener = listener
    }

    fun removeDatabaseSwitchListener(listener: () -> Unit) {
        if (databaseSwitchListener == listener) databaseSwitchListener = null
    }

    inline fun <T> transaction(block: () -> T): T = block()
}
