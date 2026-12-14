package com.Johnny.wcx.features.items.system

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.ValueCallback
import com.Johnny.wcx.features.api.net.WePacketManager
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.utils.TargetProcesses
import com.Johnny.wcx.utils.WeLogger
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap
import java.util.concurrent.Semaphore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Opt-in, passive evidence. It neither enables filters nor changes packets or WebView state. */
@Feature(
    name = "文章广告探针",
    categories = ["调试"],
    description = "只读诊断：记录文章广告位、候选请求路径与 21909 广告字段名；不含正文和参数，不读取跨域框架内部请求"
)
object ArticleAdProbe : SwitchFeature() {
    private const val TAG = "ArticleAdProbe"
    private val articleUrl = Regex("""https?://mp\.weixin\.qq\.com/(?:s(?:/[A-Za-z0-9_-]+)?/?|mp/appmsg/show)(?:[?#].*)?""")
    private val delays = longArrayOf(550L, 1_500L, 3_000L, 6_000L, 12_000L, 25_000L, 45_000L)
    override val defaultEnabled = false
    override val shouldLoadInCurrentProcess: Boolean
        get() = TargetProcesses.isInMain || TargetProcesses.currentType == TargetProcesses.PROC_TOOLS

    @Volatile private var active: Session? = null

    override fun onEnable() {
        val session = Session()
        for (method in listOf("onResume", "onPause")) {
            registerUnhook(XposedHelpers.findAndHookMethod(
                Activity::class.java, method, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val activity = param.thisObject as? Activity ?: return
                        val name = activity.javaClass.name
                        if (!name.startsWith("com.tencent.mm.") ||
                            !(name.endsWith(".TmplWebViewMMUI") || name.endsWith(".WebViewUI"))
                        ) return
                        if (method == "onResume") session.resume(activity) else session.pause(activity)
                    }
                }
            ))
        }
        active = session
        if (TargetProcesses.isInMain) WePacketManager.articleAdObserver = session::observe
    }

    override fun onDisable() {
        val session = active
        active = null
        WePacketManager.articleAdObserver = null
        session?.close()
    }

    private class Session {
        private val handler = Handler(Looper.getMainLooper())
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val pending = Semaphore(2)
        private val packetBudget = Budget(30)
        private val pageBudget = Budget(40)
        private var foreground: Page? = null // main thread only
        private fun current() = active === this && configuredEnabled

        fun observe(bytes: ByteArray) {
            if (!current() || !packetBudget.take() || !pending.tryAcquire()) return
            // Decouple bounded parsing from the response dispatcher; no reference to its
            // buffer survives the callback. Do not enqueue unlimited work if the host is busy.
            val snapshot = if (bytes.size <= ArticleAdSignals.MAX_PACKET_BYTES) bytes.copyOf() else null
            scope.launch {
                if (!current()) return@launch
                val result = snapshot?.let(ArticleAdSignals::response) ?: "oversize"
                if (current()) WeLogger.i(TAG, "network cgi=21909 before-filter unbound $result")
            }.invokeOnCompletion { pending.release() }
        }

        fun resume(activity: Activity) {
            if (!current()) return
            foreground?.let { handler.removeCallbacksAndMessages(it) }
            val page = Page(activity)
            foreground = page
            val start = SystemClock.uptimeMillis()
            for (delay in delays) {
                handler.postAtTime({
                    if (current() && foreground === page && SystemClock.uptimeMillis() <= page.deadline) {
                        runCatching { sample(page) }
                    }
                }, page, start + delay)
            }
        }

        fun pause(activity: Activity) {
            val page = foreground ?: return
            if (page.owner.get() === activity) {
                foreground = null
                handler.removeCallbacksAndMessages(page)
            }
        }

        fun close() {
            scope.cancel()
            handler.removeCallbacksAndMessages(null)
        }

        // Prefer the resumed window's view tree. A preloaded article may have no useful
        // native URL, so JS verifies the current origin and article path in all cases.
        private fun sample(page: Page) {
            val activity = page.owner.get() ?: return
            if (activity.isDestroyed || activity.isFinishing) return
            val root = activity.window?.decorView ?: return
            val token = root.windowToken ?: return
            val queue = ArrayDeque<View>()
            val checked = mutableSetOf<View>()
            val missing = mutableSetOf<Class<*>>()
            queue.add(root)
            val attempted = mutableSetOf<View>()
            var count = 0
            while (queue.isNotEmpty() && checked.size < 512 && count < 4) {
                val view = queue.removeFirst()
                if (!checked.add(view) || !view.isShown || view.windowToken !== token) continue
                if (view is ViewGroup) {
                    for (index in 0 until view.childCount) {
                        if (queue.size >= 512) break
                        view.getChildAt(index)?.let { queue.add(it) }
                    }
                }
                if (view.javaClass in missing) continue
                val method = evaluator(view)
                if (method == null) {
                    missing.add(view.javaClass)
                    continue
                }
                evaluate(page, view, method, bound = true)
                attempted.add(view)
                count++
            }

            // A TmplWebViewMMUI shell may have no actual WebView in its tree. Fall back
            // only here, never for arbitrary activities. An off-window template is NOT
            // proof that the user is reading that particular article; label it separately.
            if (!activity.javaClass.name.endsWith(".TmplWebViewMMUI") ||
                (count > 0 && (page.boundResult || !page.sampled))
            ) {
                page.sampled = true
                return
            }
            page.sampled = true
            // Rotate through the small weak cache: the first four may all be empty preload
            // shells. Skip already inspected or unrelated hosts before spending the JS budget.
            val views = ArticleAdHider.probeCandidates()
            var probes = 0
            for (offset in views.indices) {
                val view = views[page.cursor++ % views.size]
                if (view in attempted) continue
                val nativeUrl = runCatching { view.javaClass.getMethod("getUrl").invoke(view) as? String }.getOrNull()
                if (!nativeUrl.isNullOrBlank() && nativeUrl != "about:blank" &&
                    !nativeUrl.startsWith("https://mp.weixin.qq.com/__tmpl__/") &&
                    !articleUrl.matches(nativeUrl)
                ) continue
                val method = evaluator(view) ?: continue
                evaluate(page, view, method, bound = false)
                if (++probes == 4) break
            }
        }

        private fun evaluator(view: View): Method? = runCatching {
            view.javaClass.getMethod("evaluateJavascript", String::class.java, ValueCallback::class.java)
        }.getOrNull()

        private fun evaluate(page: Page, view: View, method: Method, bound: Boolean) {
            val ref = WeakReference(view)
            val request = ++page.sequence
            page.requests[view] = request
            val callback = ValueCallback<String> { raw ->
                if (raw == null || raw.length > 1024 || active !== this) return@ValueCallback
                handler.post {
                    val webView = ref.get() ?: return@post
                    val owner = page.owner.get() ?: return@post
                    if (!current() || foreground !== page || page.requests[webView] != request ||
                        owner.isFinishing || owner.isDestroyed || SystemClock.uptimeMillis() > page.deadline
                    ) return@post
                    val token = owner.window?.decorView?.windowToken ?: return@post
                    if (bound && webView.windowToken !== token) return@post
                    val summary = ArticleAdSignals.page(raw) ?: return@post
                    if (bound) page.boundResult = true
                    val label = if (bound) "window" else "unbound"
                    val line = "$label $summary"
                    if (page.reported.add(line) && pageBudget.take()) WeLogger.i(TAG, line)
                }
            }
            if (!current()) return
            runCatching { method.invoke(view, ArticleAdSignals.pageScript, callback) }
        }
    }

    private class Page(activity: Activity) {
        val owner = WeakReference(activity)
        val requests = WeakHashMap<View, Int>()
        val reported = mutableSetOf<String>()
        val deadline = SystemClock.uptimeMillis() + delays.last() + 2_000
        var cursor = 0
        var sampled = false
        var boundResult = false
        var sequence = 0
    }

    private class Budget(private val max: Int) {
        private var window = 0L
        private var used = 0

        @Synchronized fun take(): Boolean {
            val now = SystemClock.elapsedRealtime()
            if (now - window >= 60_000L) {
                window = now
                used = 0
            }
            if (used >= max) return false
            used++
            return true
        }
    }
}
