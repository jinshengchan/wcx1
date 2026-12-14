package com.Johnny.wcx.siwc

import android.app.Application
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.PowerManager
import android.os.Process
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.Johnny.wcx.constants.PackageNames
import com.Johnny.wcx.siwc.auth.SiwcAuth
import kotlinx.coroutines.*

/**
 * No RPC service, callback URI, automatic prompt, activity result, credential export or API fallback.
 * Inference and testing each require a fresh local gesture in the standalone application.
 */
class SiwcActivity : ComponentActivity() {
    private lateinit var ui: SiwcUi
    private var operation: Job? = null
    private var pickerNonce: String? = null
    private val prefs by lazy { getSharedPreferences("siwc_disclosure", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (application.packageName != PackageNames.MODULE || Application.getProcessName() != PackageNames.MODULE ||
            applicationInfo.uid != Process.myUid() ||
            (callingPackage != PackageNames.WECHAT && callingPackage != PackageNames.MODULE)) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 31) window.setHideOverlayWindows(true)
        window.decorView.filterTouchesWhenObscured = true
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= 29)
            window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS

        val input = try {
            val page = SiwcEntry.Page.entries.singleOrNull { intent.action == PackageNames.MODULE + ".CHATGPT." + it.name }
                ?: return finish()
            val enabled = intent.getBooleanExtra(SiwcEntry.EXTRA_ENABLED, false)
            if (page == SiwcEntry.Page.MANUAL || page == SiwcEntry.Page.TEXT_TASK) {
                if (callingPackage != PackageNames.WECHAT || !enabled || savedInstanceState != null) return finish()
            }
            val message = if (page == SiwcEntry.Page.MANUAL) {
                intent.getStringExtra(SiwcEntry.EXTRA_MESSAGE)?.takeIf(SiwcProtocol::validMessage) ?: return finish()
            } else null
            val task = if (page == SiwcEntry.Page.TEXT_TASK) {
                val name = intent.getStringExtra(SiwcEntry.EXTRA_TASK)
                SiwcTextTask.entries.firstOrNull { it.name == name } ?: return finish()
            } else null
            val use = if (page == SiwcEntry.Page.MODEL && intent.hasExtra(SiwcEntry.EXTRA_MODEL_USE)) {
                if (callingPackage != PackageNames.WECHAT || savedInstanceState != null) return finish()
                val name = intent.getStringExtra(SiwcEntry.EXTRA_MODEL_USE)
                val nonce = intent.getStringExtra(SiwcEntry.EXTRA_PICKER_NONCE) ?: return finish()
                if (nonce.length != 36 || java.util.UUID.fromString(nonce).toString() != nonce) return finish()
                pickerNonce = nonce
                SiwcUse.entries.firstOrNull { it.name == name } ?: return finish()
            } else null
            SiwcUi(page, enabled, message, textTask = task, pickerUse = use)
        } catch (_: Exception) {
            return finish()
        } finally {
            // Discard all untrusted launch extras, including anything not explicitly read above.
            intent = Intent()
        }
        ui = input
        enableEdgeToEdge()
        setContent { SiwcScreen(ui, ::handle) }
    }

    override fun onResume() {
        super.onResume()
        // Only inspect local encrypted state. An incoming intent or foreground transition must
        // never trigger token refresh, an HTTP request, or a previously approved operation.
        if (::ui.isInitialized && operation == null) {
            run(SiwcWork.READ) {
                val latest = SiwcAuth.status(this, ui.modelUse)
                if (ui.status != latest) ui.notice = ""
                updateStatus(latest)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        // Ignore replacement prompts; a new selection requires its own fresh Activity.
        super.onNewIntent(Intent())
        operation?.cancel()
        finish()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED != 0 ||
            (Build.VERSION.SDK_INT >= 29 && ev.flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED != 0)) return false
        return super.dispatchTouchEvent(ev)
    }

    private fun foreground() = !isFinishing && !isDestroyed && hasWindowFocus() &&
        lifecycle.currentState == Lifecycle.State.RESUMED &&
        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false &&
        getSystemService(PowerManager::class.java)?.isInteractive == true

    private fun stopRequest() {
        if (!::ui.isInitialized) return
        ui.material?.revoke()
        if (ui.busy in listOf(SiwcWork.MODELS, SiwcWork.SAMPLE, SiwcWork.REPLY, SiwcWork.TEXT_TASK)) operation?.cancel()
    }

    override fun onPause() {
        stopRequest()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) stopRequest()
    }

    override fun onDestroy() {
        operation?.cancel()
        if (::ui.isInitialized) {
            ui.selectedText = null
            ui.material?.clear()
            ui.resetCatalog()
            ui.status = null
        }
        super.onDestroy()
    }

    private fun updateStatus(status: SiwcAuth.Status?) {
        if (ui.status != status) {
            ui.resetCatalog()
            ui.limit = false
            ui.status = status
        }
        ui.welcome = status?.planEnabled == true && !prefs.getBoolean("accepted", false)
    }

    private fun run(step: SiwcWork, block: suspend () -> Unit) {
        if (operation != null) return
        ui.busy = step
        if (step != SiwcWork.READ) ui.notice = ""
        operation = lifecycleScope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                ui.notice = if (step == SiwcWork.SAMPLE || step == SiwcWork.REPLY || step == SiwcWork.TEXT_TASK)
                    "已停止等待，已提交的请求仍可能使用额度。" else "已取消。"
                throw e
            } catch (e: SiwcFailure) {
                ui.notice = e.issue.hint
                if (e.issue == SiwcIssue.LIMIT) ui.limit = true
                if (e.issue in listOf(SiwcIssue.LOGIN, SiwcIssue.SCOPE, SiwcIssue.MODEL,
                        SiwcIssue.LIMIT, SiwcIssue.UNSUPPORTED)) ui.resetCatalog()
            } catch (e: SiwcAuth.Failure) {
                ui.notice = e.message ?: "请检查登录状态。"
                ui.resetCatalog()
                updateStatus(if (step == SiwcWork.READ) null else try {
                    SiwcAuth.status(this@SiwcActivity, ui.modelUse)
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null })
            } catch (_: Exception) {
                ui.notice = "操作未完成，请检查登录状态后重试。"
                ui.resetCatalog()
            } finally {
                operation = null
                ui.busy = null
            }
        }
        operation?.start()
    }

    private fun handle(action: SiwcAction) {
        if (action == SiwcAction.WELCOME) {
            prefs.edit().putBoolean("accepted", true).apply()
            ui.welcome = false
            return
        }
        if (!foreground()) return
        if (action == SiwcAction.BACK) {
            operation?.cancel()
            finish()
            return
        }
        if (action == SiwcAction.CANCEL) {
            if (ui.busy != SiwcWork.LOGOUT && ui.busy != SiwcWork.SAVE) operation?.cancel()
            return
        }
        if (operation != null || ui.welcome) return
        val account = ui.status
        when (action) {
            SiwcAction.LOGIN -> run(SiwcWork.LOGIN) {
                ui.resetCatalog()
                val signedIn = SiwcAuth.signIn(this)
                updateStatus(if (ui.modelUse == null) signedIn else SiwcAuth.status(this, ui.modelUse))
            }
            SiwcAction.LOGOUT -> if (account?.signedIn == true) run(SiwcWork.LOGOUT) {
                ui.resetCatalog()
                SiwcAuth.signOut(this, expectedStatus = account)
                updateStatus(SiwcAuth.status(this, ui.modelUse))
                ui.notice = "已退出当前账号。"
            }
            SiwcAction.MODELS -> if (account?.signedIn == true && account.planEnabled) run(SiwcWork.MODELS) {
                val priorChoice = ui.temporarySlug
                ui.resetCatalog()
                ui.applyCatalog(confirmed(account) { SiwcTransport.models(it) }, priorChoice)
            }
            SiwcAction.SAVE -> {
                if (!ui.canSave || account == null) return
                val model = ui.selected ?: return
                val catalog = ui.models
                run(SiwcWork.SAVE) {
                    // Only the preference changed; keep this account's verified list and draft.
                    val use = ui.modelUse
                    val saved = SiwcAuth.saveDefault(this, account, catalog, model, use)
                    ui.status = saved
                    ui.material?.revoke()
                    publishSavedModelLabel(saved, model)
                }
            }
            SiwcAction.DISPLAY_MODEL -> {
                val model = ui.selected ?: return
                if (account == null || model !in ui.models || !ui.canDisplayModel) return
                run(SiwcWork.READ) {
                    val current = SiwcAuth.status(this, ui.modelUse)
                    if (current == account && publishSavedModelLabel(current, model)) finish()
                    else updateStatus(current)
                }
            }
            SiwcAction.SAMPLE, SiwcAction.REPLY -> {
                if (!ui.canGenerate || account == null) return
                val model = ui.selected ?: return
                val manual = action == SiwcAction.REPLY
                if (manual != (ui.page == SiwcEntry.Page.MANUAL)) return
                val original = if (manual) ui.selectedText?.takeIf(SiwcProtocol::validMessage) ?: return else null
                run(if (manual) SiwcWork.REPLY else SiwcWork.SAMPLE) {
                    ui.draft = null
                    val result = confirmed(account) { SiwcTransport.generate(it, model, original) }
                    if (manual) ui.draft = result
                    ui.notice = if (manual) "草稿已生成，未发送到微信。" else "模型测试通过，已收到完整回复。"
                }
            }
            SiwcAction.GENERATE_TEXT -> {
                if (!ui.canSubmitText || account == null) return
                val task = ui.textTask ?: return
                val model = ui.selected ?: return
                val preview = ui.material?.consumeApproval() ?: return
                run(SiwcWork.TEXT_TASK) {
                    ui.draft = null
                    ui.draft = confirmed(account) { SiwcTransport.generateText(it, model, task, preview) }
                }
            }
            SiwcAction.COPY -> {
                val draft = ui.draft ?: return
                try {
                    val clip = ClipData.newPlainText(ui.textTask?.title ?: "回复草稿", draft)
                    clip.description.extras = PersistableBundle().apply {
                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                    }
                    checkNotNull(getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
                    finish()
                } catch (_: Exception) { ui.notice = "未能复制，请重试。" }
            }
            SiwcAction.USAGE -> link("https://chatgpt.com/settings/usage")
            SiwcAction.PRIVACY -> link("https://openai.com/policies/privacy-policy/")
            SiwcAction.TERMS -> link("https://openai.com/policies/sign-in-with-chatgpt-terms/")
        }
    }

    private fun publishSavedModelLabel(status: SiwcAuth.Status, model: SiwcModel): Boolean {
        val use = ui.modelUse ?: return false
        val nonce = pickerNonce ?: return false
        if (ui.page != SiwcEntry.Page.MODEL || !status.purposeSaved || model.slug != status.defaultModel ||
            !SiwcProtocol.validModelId(model.slug) || callingPackage != PackageNames.WECHAT || !foreground()) return false
        // Only a deliberate gesture in the protected picker reports one saved,
        // non-authoritative label. The result never drives any request.
        setResult(RESULT_OK, Intent().putExtra(SiwcEntry.EXTRA_MODEL_USE, use.name)
            .putExtra(SiwcEntry.EXTRA_PICKER_NONCE, nonce).putExtra(SiwcEntry.EXTRA_SAVED_MODEL, model.slug))
        return true
    }

    private suspend fun <T> confirmed(status: SiwcAuth.Status, request: suspend (String) -> T): T =
        SiwcAuth.withAccessToken(this, expectedStatus = status, use = ui.modelUse) { token ->
            // Re-check after any suspending token renewal, immediately before enqueue.
            withContext(Dispatchers.Main.immediate) {
                ensureActive()
                if (!foreground() || ui.status != status) throw CancellationException()
                val value = request(token)
                ensureActive()
                if (!foreground() || ui.status != status) throw CancellationException()
                value
            }
        }

    private fun link(url: String) {
        try { SiwcAuth.openBrowser(this, Uri.parse(url)) }
        catch (_: Exception) { ui.notice = "无法打开系统浏览器。" }
    }
}
