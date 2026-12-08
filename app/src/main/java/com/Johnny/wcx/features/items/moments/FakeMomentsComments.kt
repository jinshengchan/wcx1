package com.Johnny.wcx.features.items.moments

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.HeaderViewListAdapter
import android.widget.ListView
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.recyclerview.widget.RecyclerView
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.features.api.core.WeDatabaseApi
import com.Johnny.wcx.features.api.ui.WeMomentsApi
import com.Johnny.wcx.features.api.ui.WeMomentsContextMenuApi
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.preferences.WePrefs
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.content.Button
import com.Johnny.wcx.ui.content.ContactsSelector
import com.Johnny.wcx.ui.content.DefaultColumn
import com.Johnny.wcx.ui.content.TextButton
import com.Johnny.wcx.ui.utils.StarIcon
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.android.getTopMostActivity
import com.Johnny.wcx.utils.android.showToast
import com.Johnny.wcx.utils.reflection.ClassLoaders
import com.tencent.mm.protocal.protobuf.SnsObject
import dev.ujhhgtg.reflekt.reflekt
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.lang.reflect.Modifier

@Feature(name = "朋友圈伪评论", categories = ["朋友圈"], description = "在自己的朋友圈显示仅本机可见的评论")
object FakeMomentsComments : SwitchFeature(), WeMomentsContextMenuApi.IMenuItemsProvider {
    private const val TAG = "FakeMomentsComments"
    private const val DISPLAY_PREFIX = "[本机] "
    private val json = Json { ignoreUnknownKeys = true }
    @Serializable private data class Comment(val wxId: String, val name: String, val text: String, val time: Int)
    @Serializable private data class LocalComments(
        val posts: Map<String, List<Comment>> = emptyMap(),
        val templates: List<String> = emptyList(),
    )
    private var accountCache = ""
    private var cache = LocalComments()

    override fun onEnable() {
        val snsInfo = ClassLoaders.HOST.loadClass("com.tencent.mm.plugin.sns.storage.SnsInfo")
        val commentClass = runCatching {
            ClassLoaders.HOST.loadClass("com.tencent.mm.protocal.protobuf.SnsCommentInfo")
        }.getOrElse {
            ClassLoaders.HOST.loadClass("com.tencent.mm.plugin.sns.ui.SnsCommentFooter")
                .getMethod("getCommentInfo").returnType
        }
        val commentConstructor = commentClass.getDeclaredConstructor().apply { isAccessible = true }
        val fields = commentClass.fields.associateBy { it.name }
        val user = fields["username"] ?: fields["userName"] ?: error("找不到评论用户字段")
        val text = fields["content"] ?: fields["Content"] ?: error("找不到评论文本字段")
        val nicknameField = fields["nickname"] ?: fields["nickName"]
        val time = fields["createTime"] ?: fields["CreateTime"]
        val parse = SnsObject::class.reflekt().firstMethod {
            this.name = "parseFrom"
            parameters(ByteArray::class)
            superclass()
        }.self.apply { isAccessible = true }
        val getters = snsInfo.declaredMethods.filter {
            it.parameterCount == 0 && it.returnType == SnsObject::class.java &&
                !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) && !Modifier.isNative(it.modifiers)
        }
        check(getters.isNotEmpty()) { "找不到朋友圈评论读取入口" }
        for (getter in getters) getter.hookAfter {
            if (Looper.myLooper() != Looper.getMainLooper() || !configuredEnabled) return@hookAfter
            val info = thisObject ?: return@hookAfter
            val account = WeApi.selfWxId
            if (account.isBlank()) return@hookAfter
            val posts = settings(account).posts
            if (posts.isEmpty()) return@hookAfter
            val id = snsId(info) ?: return@hookAfter
            val comments = posts[id] ?: return@hookAfter
            val source = result as? SnsObject ?: return@hookAfter
            // The network and database paths must keep the original object untouched.
            if (source.Username != account && runCatching { WeMomentsApi.getOwnerWxId(info) }.getOrNull() != account) return@hookAfter
            val stack = Thread.currentThread().stackTrace
            if (stack.none { it.className.startsWith("com.tencent.mm.plugin.sns.ui.") } ||
                stack.none {
                    it.methodName == "getView" || it.methodName == "onBindViewHolder" ||
                        it.className.startsWith("androidx.recyclerview.widget.RecyclerView")
                }
            ) return@hookAfter
            val copy = runCatching {
                SnsObject().also { target ->
                    parse.invoke(target, source.toByteArray())
                    val displayComments = target.CommentUserList ?: java.util.LinkedList<Any>().also {
                        target.CommentUserList = it
                    }
                    val previousSize = displayComments.size
                    for (comment in comments) {
                        val localText = DISPLAY_PREFIX + comment.text
                        if (displayComments.any { user.get(it) == comment.wxId && text.get(it) == localText }) continue
                        val item = commentConstructor.newInstance()
                        user.set(item, comment.wxId)
                        nicknameField?.set(item, comment.name)
                        text.set(item, localText)
                        if (time != null) {
                            when (time.type) {
                                Int::class.javaPrimitiveType -> time.setInt(item, comment.time)
                                Long::class.javaPrimitiveType -> time.setLong(item, comment.time.toLong())
                            }
                        }
                        displayComments.add(item)
                    }
                    target.CommentCount += displayComments.size - previousSize
                    target.CommentUserListCount = displayComments.size
                }
            }.onFailure { WeLogger.w(TAG, "Could not render local comments", it) }.getOrNull()
            if (copy != null) result = copy
        }
        WeMomentsContextMenuApi.addProvider(this)
    }

    override fun onDisable() {
        WeMomentsContextMenuApi.removeProvider(this)
        getTopMostActivity()?.let(::refresh)
    }

    override fun getMenuItems() = listOf(
        WeMomentsContextMenuApi.MenuItem(777307, "本机评论", StarIcon, { moment, _ ->
            val self = WeApi.selfWxId
            self.isNotBlank() && WeMomentsApi.getOwnerWxId(moment) == self
        }) { moment ->
            val account = WeApi.selfWxId
            val id = moment.snsInfo?.let(::snsId) ?: return@MenuItem
            if (account.isBlank() || WeMomentsApi.getOwnerWxId(moment) != account) return@MenuItem
            showOptions(moment.activity, account, id)
        }
    )

    private fun showOptions(activity: Activity, account: String, id: String) {
        showComposeDialog(activity) {
            var text by remember { mutableStateOf("") }
            var currentSettings by remember { mutableStateOf(settings(account)) }
            AlertDialogContent(
                title = { Text("本机评论") },
                text = {
                    DefaultColumn(scrollable = true) {
                        val current = currentSettings.posts[id].orEmpty()
                        Text("已添加 ${current.size} 条，仅在本机显示。")
                        OutlinedTextField(text, { text = it.take(240) }, label = { Text("评论内容") })
                        currentSettings.templates.forEach { template -> TextButton({ text = template }) { Text(template) } }
                        Row {
                            TextButton(onClick = {
                                if (save(account) { it.copy(templates = (listOf(text.trim()) + it.templates).distinct().take(6)) }) {
                                    currentSettings = settings(account)
                                    showToast("模板已保存")
                                }
                            }, enabled = text.isNotBlank()) { Text("存为模板") }
                            TextButton(onClick = { currentSettings.templates.randomOrNull()?.let { text = it } },
                                enabled = currentSettings.templates.isNotEmpty()) { Text("随机模板") }
                        }
                    }
                },
                confirmButton = {
                    Button(enabled = text.isNotBlank(), onClick = {
                        val contacts = runCatching {
                            check(account == WeApi.selfWxId)
                            WeDatabaseApi.getFriends()
                        }.getOrElse {
                            showToast("无法读取当前账号的好友")
                            return@Button
                        }
                        val content = text.trim()
                        onDismiss()
                        showComposeDialog(activity) {
                            ContactsSelector("选择评论者", contacts, emptySet(), onDismiss) { ids ->
                                val time = (System.currentTimeMillis() / 1000).toInt()
                                val additions = contacts.filter { it.wxId in ids }
                                    .map { Comment(it.wxId, it.displayName, content, time) }
                                if (additions.isNotEmpty() && save(account) { state ->
                                        val merged = (state.posts[id].orEmpty() + additions)
                                            .distinctBy { it.wxId to it.text }.takeLast(50)
                                        state.copy(posts = state.posts + (id to merged))
                                    }
                                ) refresh(activity)
                                onDismiss()
                            }
                        }
                    }) { Text("选好友并追加") }
                },
                dismissButton = {
                    Row {
                        TextButton(onClick = {
                            if (save(account) { it.copy(posts = it.posts - id) }) refresh(activity)
                            onDismiss()
                        }, enabled = !currentSettings.posts[id].isNullOrEmpty()) { Text("清空本机评论") }
                        TextButton(onDismiss) { Text("关闭") }
                    }
                },
            )
        }
    }

    private fun snsId(info: Any): String? = runCatching {
        (info.reflekt().getField("field_snsId", true) as? Number)?.toLong()?.takeIf { it != 0L }?.toString()
    }.getOrNull()

    private fun pref(account: String) = "moments_local_comments_v1_$account"

    private fun settings(account: String): LocalComments {
        if (accountCache != account) {
            cache = runCatching { json.decodeFromString<LocalComments>(WePrefs.getStringOrDef(pref(account), "{}")) }
                .getOrDefault(LocalComments())
            accountCache = account
        }
        return cache
    }

    private fun save(account: String, transform: (LocalComments) -> LocalComments): Boolean {
        if (account != WeApi.selfWxId) {
            showToast("微信账号已切换")
            return false
        }
        val next = transform(settings(account))
        WePrefs.putString(pref(account), json.encodeToString(next))
        cache = next
        return true
    }

    private fun refresh(activity: Activity) {
        fun invalidate(view: View) {
            when (view) {
                is RecyclerView -> view.adapter?.notifyDataSetChanged()
                is ListView -> {
                    val adapter = view.adapter
                    val rows = (adapter as? HeaderViewListAdapter)?.wrappedAdapter ?: adapter
                    (rows as? BaseAdapter)?.notifyDataSetChanged()
                }
                is ViewGroup -> for (index in 0 until view.childCount) invalidate(view.getChildAt(index))
            }
        }
        if (activity.javaClass.name.startsWith("com.tencent.mm.plugin.sns.")) {
            activity.window.decorView.post { invalidate(activity.window.decorView) }
        }
    }
}
