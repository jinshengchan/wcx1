package com.Johnny.wcx.siwc.auth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.WindowManager
import com.Johnny.wcx.siwc.SiwcModel
import com.Johnny.wcx.siwc.SiwcUse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Direct, local, open-source Sign in with ChatGPT. No credential is sent to the hooked host.
 * https://developers.openai.com/siwc/token-sharing-open-source/profiles-and-sessions
 */
internal object SiwcAuth {
    data class Status(
        val signedIn: Boolean,
        val planEnabled: Boolean,
        val accountLabel: String? = null,
        private val revision: String? = null,
        val defaultModel: String? = null,
        val defaultUnreadable: Boolean = false,
        val purposeSaved: Boolean = false,
    ) {
        override fun toString() = "Status(signedIn=$signedIn, planEnabled=$planEnabled)"
    }

    class Failure internal constructor(message: String) : Exception(message)

    // The standalone main process is the only permitted owner. Serialize rotations, switches,
    // and user-confirmed inference so a different registration cannot inherit an approval.
    private val gate = Mutex()
    private val signingOut = AtomicBoolean()
    @Volatile private var activeJob: Job? = null
    private var pending: PendingRegistration? = null // under gate; never saved as a verified registration

    suspend fun status(context: Context, use: SiwcUse? = null): Status = withContext(Dispatchers.IO) {
        val vault = safe { CredentialVault(context) }
        gate.withLock { safe { vault.read()?.let { vault.status(it, use) } ?: Status(false, false) } }
    }

    /** Local preference only. Never refresh credentials or infer a model from a launch intent. */
    suspend fun saveDefault(
        context: Context,
        expectedStatus: Status,
        catalog: List<SiwcModel>,
        selected: SiwcModel,
        use: SiwcUse? = null,
    ): Status = exclusive(context) { vault ->
        safe {
            val accounts = vault.read() ?: throw Failure("请先登录 ChatGPT")
            if (expectedStatus != vault.status(accounts, use)) throw Failure("账号或默认模型已变更，请重新测试连接")
            val tokens = accounts.active?.tokens ?: throw Failure("请先登录 ChatGPT")
            if (!tokens.planEnabled || tokens.expiresAt <= System.currentTimeMillis() / 1000L)
                throw Failure("授权已变更或过期，请重新测试连接")
            if (selected !in catalog) throw Failure("请重新测试连接并选择可用模型")
            currentCoroutineContext().ensureActive()
            if (signingOut.get()) throw Failure("正在退出登录")
            try {
                vault.saveDefault(accounts, selected.slug, use)
            } catch (_: Exception) {
                throw Failure("未能确认默认模型已保存，请检查设备存储并重试")
            }
            vault.status(accounts, use).also { saved ->
                if (saved.defaultModel != selected.slug || (use != null && !saved.purposeSaved))
                    throw Failure("未能确认模型已保存，请检查设备存储并重试")
            }
        }
    }

    suspend fun signIn(activity: Activity): Status = exclusive(activity) { vault ->
        safe {
            val accounts = vault.read() ?: Accounts("urn:uuid:" + UUID.randomUUID()).also(vault::write)
            val retry = pending?.clientFor(accounts.host)
            pending = null
            val index = if (accounts.entries.isEmpty() && retry == null) -1
                else chooseAccount(activity, accounts, retry != null)
            val chosen = accounts.entries.getOrNull(index)
            val client = if (index == accounts.entries.size) retry else chosen?.client
            val consent = chosen?.tokens?.planEnabled == false
            val (attempt, grant) = receiveGrant(accounts.host, client, consent) { url ->
                withContext(Dispatchers.Main.immediate) { launchBrowser(activity, Uri.parse(url)) }
            }
            val verified = try {
                OAuthServer.exchange(attempt, grant, chosen)
            } catch (_: ExpiredCode) {
                if (client == null && accounts.entries.none { it.client == grant.clientId }) {
                    pending = PendingRegistration(accounts.host, grant.clientId)
                }
                throw Failure("本次授权码已失效，请重新登录")
            }
            currentCoroutineContext().ensureActive()
            val next = accounts.signedIn(
                verified.client, verified.subject, checkNotNull(verified.tokens), verified.maskedEmail
            )
            vault.write(next)
            vault.status(next)
        }
    }

    suspend fun signOut(context: Context, expectedStatus: Status) = withContext(Dispatchers.IO + NonCancellable) {
        val vault = safe { CredentialVault(context) }
        if (!signingOut.compareAndSet(false, true)) throw Failure("正在退出登录")
        try {
            activeJob?.cancel()
            gate.withLock {
                safe {
                    pending = null
                    val accounts = vault.read() ?: return@safe
                    // A preference saved on another screen must never block a valid logout.
                    if (expectedStatus.copy(defaultModel = null, defaultUnreadable = false, purposeSaved = false) != accounts.status())
                        throw Failure("登录状态已变更，请重新确认")
                    val selected = accounts.active ?: return@safe
                    if (selected.tokens == null) return@safe
                    val confirmed = try {
                        OAuthServer.revoke(selected)
                    } finally {
                        vault.write(accounts.replaceTokens(null))
                    }
                    if (!confirmed) throw Failure("本机已退出，未确认远程撤销。请在 ChatGPT 设置中断开 WCX")
                }
            }
        } finally {
            signingOut.set(false)
        }
    }

    /** Only call from the trusted Responses transport after foreground user confirmation. */
    suspend fun <T> withAccessToken(
        context: Context,
        expectedStatus: Status,
        use: SiwcUse? = null,
        block: suspend (String) -> T,
    ): T = exclusive(context) { vault ->
        val token = safe {
            val accounts = vault.read() ?: throw Failure("请先登录 ChatGPT")
            if (expectedStatus != vault.status(accounts, use)) {
                throw Failure("账号或默认模型已变更，请重新测试连接")
            }
            val selected = accounts.active ?: throw Failure("请先登录 ChatGPT")
            var tokens = selected.tokens ?: throw Failure("请先登录 ChatGPT")
            if (!tokens.planEnabled) throw Failure("请先授权使用 ChatGPT 套餐")
            if (tokens.expiresAt <= System.currentTimeMillis() / 1000L + 60) {
                if (tokens.refresh == null) throw Failure("授权即将到期，请重新登录")
                tokens = try {
                    checkNotNull(OAuthServer.refresh(selected).tokens)
                } catch (_: ExpiredGrant) {
                    vault.write(accounts.replaceTokens(null))
                    throw Failure("ChatGPT 登录已失效，请重新登录")
                }
                // No suspension point between receiving a verified rotation and committing it.
                vault.write(accounts.replaceTokens(tokens))
                if (!tokens.planEnabled) throw Failure("ChatGPT 套餐权限已变更，请重新授权")
            }
            tokens.access
        }
        currentCoroutineContext().ensureActive()
        block(token)
    }

    private suspend fun <T> exclusive(context: Context, action: suspend (CredentialVault) -> T): T =
        withContext(Dispatchers.IO) {
            val vault = safe { CredentialVault(context) }
            if (!gate.tryLock()) throw Failure("正在处理其他账号操作，请稍后重试")
            try {
                activeJob = currentCoroutineContext().job
                if (signingOut.get()) throw Failure("正在退出登录")
                currentCoroutineContext().ensureActive()
                action(vault)
            } finally {
                activeJob = null
                gate.unlock()
            }
        }

    private suspend fun chooseAccount(activity: Activity, accounts: Accounts, canRetry: Boolean): Int =
        withContext(Dispatchers.Main.immediate) {
            if (activity.isFinishing || activity.isDestroyed) throw Failure("请重新打开登录页")
            suspendCancellableCoroutine { cont ->
                val options = accounts.entries.mapIndexed { i, entry ->
                    accounts.label(i) + when {
                        entry.tokens == null -> " · 已退出"
                        i == accounts.selected -> " · 当前账号"
                        else -> ""
                    }
                } + listOfNotNull(
                    "继续上次未完成的登录".takeIf { canRetry }, "添加其他 ChatGPT 账号"
                )
                val dialog = AlertDialog.Builder(activity)
                    .setTitle("选择 ChatGPT 账号")
                    .setItems(options.toTypedArray()) { _, which ->
                        if (cont.isActive) cont.resume(which)
                    }
                    .setNegativeButton("取消") { d, _ -> d.cancel() }
                    .setOnCancelListener { if (cont.isActive) cont.resumeWithException(Failure("已取消登录")) }
                    .create()
                dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                dialog.show()
                dialog.listView.filterTouchesWhenObscured = true
                cont.invokeOnCancellation { activity.runOnUiThread { dialog.dismiss() } }
            }
        }

    fun openBrowser(activity: Activity, uri: Uri) {
        safe {
            standalone(activity)
            if (uri.toString() !in setOf(
                    "https://chatgpt.com/settings/usage",
                    "https://openai.com/policies/sign-in-with-chatgpt-terms/",
                    "https://openai.com/policies/privacy-policy/",
                )
            ) throw Failure("不受支持的链接")
            launchBrowser(activity, uri)
        }
    }

    @Suppress("DEPRECATION")
    private fun launchBrowser(activity: Activity, uri: Uri) {
        if (activity.isFinishing || activity.isDestroyed) throw Failure("请重新打开登录页")
        // Resolve a generic HTTPS page (never fetched) instead of a domain-specific deep link.
        // Explicit components exclude WebViews and non-browser handlers for the actual URL.
        val generic = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org/"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val manager = activity.packageManager
        val flags = PackageManager.MATCH_DEFAULT_ONLY or PackageManager.GET_RESOLVED_FILTER
        val browsers = manager.queryIntentActivities(generic, flags)
            .filter { it.filter?.countDataAuthorities() == 0 && it.activityInfo.exported }
            .distinctBy { it.activityInfo.packageName }
        if (browsers.isEmpty()) throw Failure("未找到可用浏览器，请先设置系统默认浏览器")
        val default = manager.resolveActivity(generic, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        val targets = browsers.map {
            Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
                .setClassName(it.activityInfo.packageName, it.activityInfo.name)
        }
        val preferred = targets.firstOrNull { it.component?.packageName == default } ?: targets.singleOrNull()
        val launch = preferred ?: Intent.createChooser(targets.first(), "选择浏览器")
            .putExtra(Intent.EXTRA_INITIAL_INTENTS, targets.drop(1).toTypedArray())
        try {
            activity.startActivity(launch)
        } catch (_: Exception) {
            throw Failure("无法打开系统浏览器，请检查默认浏览器设置")
        }
    }

    private inline fun <T> safe(block: () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Failure) {
        throw e
    } catch (_: IOException) {
        throw Failure("无法完成授权，请检查网络和设备存储后重试")
    } catch (_: Exception) {
        // Never forward provider error descriptions, URLs, JSON exceptions, or OS diagnostics.
        throw Failure("无法安全读取或更新登录信息，请检查设备安全设置")
    }
}
