package com.Johnny.wcx.features.items.system

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.ValueCallback
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.utils.TargetProcesses
import com.Johnny.wcx.utils.WeLogger
import com.Johnny.wcx.utils.reflection.ClassLoaders
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import org.json.JSONObject
import org.json.JSONTokener
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Test branch v8: article-scoped CSS plus inline DOM filtering, no blocking scan thread.
 * Each WebView has an independent callback deadline; stale pages cannot delay a live article.
 * The existing qe rule and log-confirmed qg/qh/qj templates are restricted to article pages.
 * Explicit ad slots cover body/footer/comment ads; no parent/text-based blanket deletion.
 */
@Feature(
    name = "隐藏文章内广告卡",
    categories = ["公众号"],
    description = "页面层：隐藏正文、底部及留言广告；v8 跟随开关撤销 CSS 和监听，默认关闭"
)
object ArticleAdHider : SwitchFeature() {
    private const val TAG = "ArticleAdHider"
    override val underArticleAdMaster: Boolean = true
    override val defaultEnabled: Boolean = false
    // The controller stays available even when filtering is off, to observe saved changes.
    override val keepControllerEnabled: Boolean = true
    override val shouldLoadInCurrentProcess: Boolean = true

    // Exported by tests directly from this literal: this is the exact script sent to WeChat.
    internal val HIDE_JS = """
(function () {
    if (window.__wcxArticleAdV6) window.__wcxArticleAdV6.stop();
    if (window.__wcxArticleAdV7) window.__wcxArticleAdV7.stop();
    var key = '__wcxArticleAdV8';
    function article() {
        return location.hostname === 'mp.weixin.qq.com' &&
            /^\/(?:s(?:\/[A-Za-z0-9_-]+)?\/?|mp\/appmsg\/show)$/.test(location.pathname);
    }
    var previous = window[key];
    // Replace an older v8 observer too: it may lack the latest template rules.
    if (previous && previous.revision !== 'qj1') { previous.stop(); previous = null; }
    if (!article()) {
        if (previous) previous.stop();
        return JSON.stringify({article:false});
    }
    if (previous) { previous.scan(); return previous.report(); }
    var stopped = false, total = 0, reapplied = 0;
    var changed = [], hidden = new Map();
    var styleId = '__wcx_article_ads_v8_style';
    var sheet = null;
    function ensureStyle() {
        if (sheet && sheet.isConnected) return;
        sheet = document.createElement('style');
        sheet.id = styleId;
        sheet.textContent = '#js_ad_area,#js_bottom_ad_area,#js_middle_ad_area,#js_top_ad_area,' +
            '#js_sponsor_ad_area,#js_comment_ad_area,#js_cmt_ad_area,' +
            '.mpda_bottom_container,.comment-ad-container,li.cidad_comment_constant_key,' +
            'iframe[src^="https://wxa.wxs.qq.com/tmpl/qe/"],' +
            'iframe[src^="http://wxa.wxs.qq.com/tmpl/qe/"],' +
            'iframe[src^="//wxa.wxs.qq.com/tmpl/qe/"],' +
            'iframe[src="https://wxa.wxs.qq.com/tmpl/qg/base_tmpl.html"],' +
            'iframe[src^="https://wxa.wxs.qq.com/tmpl/qg/base_tmpl.html?"],' +
            'iframe[src="http://wxa.wxs.qq.com/tmpl/qg/base_tmpl.html"],' +
            'iframe[src^="http://wxa.wxs.qq.com/tmpl/qg/base_tmpl.html?"],' +
            'iframe[src="//wxa.wxs.qq.com/tmpl/qg/base_tmpl.html"],' +
            'iframe[src^="//wxa.wxs.qq.com/tmpl/qg/base_tmpl.html?"],' +
            'iframe[src="https://wxa.wxs.qq.com/tmpl/qh/base_tmpl.html"],' +
            'iframe[src^="https://wxa.wxs.qq.com/tmpl/qh/base_tmpl.html?"],' +
            'iframe[src="http://wxa.wxs.qq.com/tmpl/qh/base_tmpl.html"],' +
            'iframe[src^="http://wxa.wxs.qq.com/tmpl/qh/base_tmpl.html?"],' +
            'iframe[src="//wxa.wxs.qq.com/tmpl/qh/base_tmpl.html"],' +
            'iframe[src^="//wxa.wxs.qq.com/tmpl/qh/base_tmpl.html?"],' +
            'iframe[src="https://wxa.wxs.qq.com/tmpl/qj/base_tmpl.html"],' +
            'iframe[src^="https://wxa.wxs.qq.com/tmpl/qj/base_tmpl.html?"],' +
            'iframe[src="http://wxa.wxs.qq.com/tmpl/qj/base_tmpl.html"],' +
            'iframe[src^="http://wxa.wxs.qq.com/tmpl/qj/base_tmpl.html?"],' +
            'iframe[src="//wxa.wxs.qq.com/tmpl/qj/base_tmpl.html"],' +
            'iframe[src^="//wxa.wxs.qq.com/tmpl/qj/base_tmpl.html?"]{display:none!important;}';
        (document.head || document.documentElement).appendChild(sheet);
    }
    var slots = '#js_ad_area,#js_bottom_ad_area,#js_middle_ad_area,#js_top_ad_area,#js_sponsor_ad_area,#js_comment_ad_area,#js_cmt_ad_area';
    function hide(el, rule) {
        if (hidden.has(el)) {
            if (el.style.getPropertyValue('display') !== 'none' || el.style.getPropertyPriority('display') !== 'important') {
                el.style.setProperty('display', 'none', 'important');
                reapplied++;
            }
            return;
        }
        // Store only our exact element/style changes; never collapse arbitrary ancestors.
        hidden.set(el, {value:el.style.getPropertyValue('display'), priority:el.style.getPropertyPriority('display')});
        el.style.setProperty('display', 'none', 'important');
        total++;
        if (changed.length < 8) changed.push(rule + ':' + el.tagName + '#' + (el.id || '').slice(0,60) + '.' + String(el.className || '').slice(0,80));
    }
    function restore(old, el) {
        if (el.style.getPropertyValue('display') === 'none' && el.style.getPropertyPriority('display') === 'important') {
            if (old.value) el.style.setProperty('display', old.value, old.priority);
            else el.style.removeProperty('display');
        }
    }
    function scan() {
        if (stopped) return;
        if (!article()) { state.stop(); return; }
        ensureStyle();
        // Do not retain detached nodes when WeChat replaces its preloaded article DOM.
        hidden.forEach(function (old, el) {
            if (!el.isConnected) {
                restore(old, el);
                hidden.delete(el);
            }
        });
        document.querySelectorAll(slots).forEach(function (el) { hide(el, 'slot'); });
        document.querySelectorAll('iframe[src]').forEach(function (el) {
            try {
                var u = new URL(el.getAttribute('src'), location.href);
                var qe = /^\/tmpl\/qe\//.test(u.pathname);
                var qg = u.pathname === '/tmpl/qg/base_tmpl.html';
                var qh = u.pathname === '/tmpl/qh/base_tmpl.html';
                // qj is the ad-only template observed in phone article probes.
                var qj = u.pathname === '/tmpl/qj/base_tmpl.html' &&
                    (u.protocol === 'https:' || u.protocol === 'http:') && !u.port;
                if (u.hostname === 'wxa.wxs.qq.com' && (qe || qg || qh || qj)) {
                    hide(el, qj ? 'qj-ad' : qh ? 'qh-ad' : qg ? 'qg-ad' : 'qe-test');
                    // Device log: body ads are direct iframe children of MPCPC.
                    // Never collapse js_content or any arbitrary ancestor.
                    var body = el.parentElement;
                    if ((qg || qh || qj) && body && body.tagName === 'MPCPC') hide(body, 'body-ad');
                    // Confirmed by 2026-10-25 device log: collapse only specific ad wrappers.
                    var bottom = el.closest('.mpda_bottom_container');
                    if (bottom) hide(bottom, 'bottom-ad');
                    var comment = el.closest('.comment-ad-container');
                    if (comment) {
                        hide(comment, 'comment-ad');
                        var row = comment.closest('li.cidad_comment_constant_key');
                        if (row) hide(row, 'comment-ad-row');
                    }
                }
            } catch (_) {}
        });
    }
    // MutationObserver already batches changes in a microtask. Do not defer to a timer:
    // that yields another rendering opportunity and makes the ad flash before being hidden.
    var observer = new MutationObserver(scan);
    var state = {
        revision:'qj1',
        scan:scan,
        report:function () {
            var result = JSON.stringify({article:true,hidden:total,reapplied:reapplied,css:!!(sheet && sheet.isConnected),changed:changed});
            changed = [];
            return result;
        },
        stop:function () {
            if (stopped) return;
            stopped = true; observer.disconnect();
            window.removeEventListener('pagehide', state.stop);
            if (sheet && sheet.parentNode) sheet.parentNode.removeChild(sheet);
            sheet = null;
            hidden.forEach(function (old, el) {
                restore(old, el);
            });
            hidden.clear();
            if (window[key] === state) delete window[key];
        }
    };
    window[key] = state;
    observer.observe(document.documentElement, {subtree:true,childList:true,attributes:true,attributeFilter:['src','id','style','class']});
    window.addEventListener('pagehide', state.stop);
    scan();
    return state.report();
})()
""".trimIndent()

    internal const val STOP_JS = "(function(){['__wcxArticleAdV6','__wcxArticleAdV7','__wcxArticleAdV8'].forEach(function(k){if(window[k])window[k].stop();});return 'cleaned';})()"
    private val handler = Handler(Looper.getMainLooper())
    // Accessed only on main thread, values never retain a WebView.
    private data class State(var request: Long = 0, var deadline: Long = 0, var failures: Int = 0,
                             var retryAt: Long = 0, var lastTotal: Int = -1, var lastReapplied: Int = -1, var cleaned: Boolean = false)
    private val captured = WeakHashMap<Any, State>()

    /** Main-thread, short-lived snapshot of the existing weak constructor/navigation cache.
     * A preloaded article can be outside the Activity's decor, even with getUrl() empty.
     * The probe must independently check the current article origin, even for past hits. */
    internal fun probeCandidates(): List<android.view.View> {
        if (Looper.myLooper() != Looper.getMainLooper()) return emptyList()
        return captured.entries.sortedWith(
            compareByDescending<Map.Entry<Any, State>> { it.value.lastTotal >= 0 }
                .thenByDescending { it.value.request }
        ).asSequence().mapNotNull { it.key as? android.view.View }.take(32).toList()
    }

    private var running = false
    private var lastDesired: Boolean? = null
    private var generation = 0
    private var nextRequest = 0L
    private val sweep = object : Runnable {
        override fun run() {
            if (!running) return
            val desired = isMasterGroupEnabled
            if (lastDesired != desired) {
                lastDesired = desired
                // A new desired state supersedes both pending injection and cleanup.
                // In particular, re-enable must not inherit a failed cleanup's backoff.
                captured.values.forEach { state ->
                    state.request = ++nextRequest
                    state.deadline = 0
                    state.retryAt = 0
                    state.cleaned = false
                }
                WeLogger.i(TAG, "v8 saved switch=$desired process=${TargetProcesses.currentName}")
            }
            captured.entries.toList().forEach { (view, state) -> evaluate(view, state) }
            handler.postDelayed(this, 500L)
        }
    }

    override fun onEnable() {
        generation++
        running = true
        for (name in listOf("android.webkit.WebView", "com.tencent.xweb.WebView", "com.tencent.smtt.sdk.WebView")) {
            val clazz = runCatching { Class.forName(name, false, ClassLoaders.HOST) }.getOrNull() ?: continue
            val capture = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val view = param.thisObject ?: return
                    handler.post {
                        if (running) {
                            val state = captured.getOrPut(view) { State() }
                            state.cleaned = false
                            state.request = ++nextRequest
                            state.deadline = 0
                            state.retryAt = 0
                            evaluate(view, state)
                        }
                    }
                }
            }
            XposedBridge.hookAllConstructors(clazz, capture).forEach { registerUnhook(it) }
            // Re-capture reused/preloaded WebViews when navigation restarts after a failed document.
            XposedBridge.hookAllMethods(clazz, "loadUrl", capture).forEach { registerUnhook(it) }
            for (method in listOf("reload", "goBack", "goForward", "loadData", "loadDataWithBaseURL")) {
                XposedBridge.hookAllMethods(clazz, method, capture).forEach { registerUnhook(it) }
            }
        }
        // Preloaded articles may switch documents without creating another WebView.
        registerUnhook(XposedBridge.hookMethod(
            android.app.Activity::class.java.getDeclaredMethod("onResume"),
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? android.app.Activity ?: return
                    if (!activity.javaClass.name.contains("WebView")) return
                    val epoch = generation
                    for (delay in longArrayOf(0L, 100L, 300L)) {
                        handler.postDelayed({
                            if (running && generation == epoch) {
                                captured.entries.toList().forEach { (view, state) ->
                                    state.retryAt = 0
                                    evaluate(view, state)
                                }
                            }
                        }, delay)
                    }
                }
            }
        ))
        handler.removeCallbacks(sweep)
        handler.post(sweep)
        WeLogger.i(TAG, "v8 asynchronous DOM hider enabled: ${TargetProcesses.currentName}")
    }

    private fun invokeJs(view: Any, script: String, callback: ValueCallback<String>) {
        val method = view.javaClass.methods.firstOrNull {
            it.name == "evaluateJavascript" && it.parameterTypes.size == 2 &&
                it.parameterTypes[0] == String::class.java &&
                it.parameterTypes[1].isAssignableFrom(callback.javaClass)
        } ?: error("evaluateJavascript unavailable: ${view.javaClass.name}")
        method.invoke(view, script, callback)
    }

    private fun evaluate(view: Any, state: State) {
        val now = SystemClock.uptimeMillis()
        if (!isMasterGroupEnabled) {
            cleanDisabledPage(view, state, now)
            return
        }
        state.cleaned = false
        if (state.deadline != 0L) {
            if (now < state.deadline) return
            state.deadline = 0
            state.request = ++nextRequest // Ignore any late callback from the expired request.
            state.failures++
            state.retryAt = now + 15_000L
        }
        if (now < state.retryAt) return
        val request = ++nextRequest
        val epoch = generation
        val reference = WeakReference(view)
        state.request = request
        state.deadline = now + 2000L
        try {
            invokeJs(view, HIDE_JS, ValueCallback { result ->
                handler.post {
                    val current = reference.get() ?: return@post
                    if (!running || epoch != generation || captured[current] !== state || state.request != request) return@post
                    state.deadline = 0
                    if (!isMasterGroupEnabled) {
                        state.cleaned = false
                        cleanDisabledPage(current, state, SystemClock.uptimeMillis())
                        return@post
                    }
                    val json = runCatching {
                        val value = JSONTokener(result ?: "null").nextValue()
                        if (value is String) JSONObject(value) else value as? JSONObject
                    }.getOrNull()
                    if (json == null) {
                        state.failures++
                        state.retryAt = SystemClock.uptimeMillis() + 15_000L
                        return@post
                    }
                    state.failures = 0
                    val article = json.optBoolean("article")
                    if (!article) { state.lastTotal = -1; state.lastReapplied = -1 }
                    state.retryAt = SystemClock.uptimeMillis() + 500L
                    val total = json.optInt("hidden", 0)
                    val reapplied = json.optInt("reapplied", 0)
                    if (article && (total != state.lastTotal || reapplied != state.lastReapplied)) {
                        state.lastTotal = total
                        state.lastReapplied = reapplied
                        WeLogger.i(TAG, "v8 article hidden=$total reapplied=$reapplied rules=${json.optJSONArray("changed")} class=${current.javaClass.name}")
                    }
                }
            })
        } catch (ex: Exception) {
            state.deadline = 0
            state.failures++
            state.retryAt = now + 15_000L
            if (state.failures == 1) WeLogger.w(TAG, "v8 evaluate unavailable: ${view.javaClass.name}", ex)
        }
    }

    /** Retry cleanup until the page acknowledges it; an injected observer is independent of hooks. */
    private fun cleanDisabledPage(view: Any, state: State, now: Long) {
        if (state.cleaned || (state.deadline != 0L && now < state.deadline) || now < state.retryAt) return
        val request = ++nextRequest
        val epoch = generation
        val reference = WeakReference(view)
        state.request = request
        state.deadline = now + 2000L
        try {
            invokeJs(view, STOP_JS, ValueCallback { result ->
                handler.post {
                    val current = reference.get() ?: return@post
                    if (!running || epoch != generation || captured[current] !== state || state.request != request) return@post
                    state.deadline = 0
                    val acknowledged = runCatching { JSONTokener(result ?: "null").nextValue() == "cleaned" }.getOrDefault(false)
                    state.cleaned = acknowledged && !isMasterGroupEnabled
                    state.lastTotal = -1
                    state.lastReapplied = -1
                    state.retryAt = SystemClock.uptimeMillis() + if (acknowledged) 0L else 2000L
                    if (state.cleaned) WeLogger.i(TAG, "v8 disabled cleanup acknowledged class=${current.javaClass.name}")
                }
            })
        } catch (_: Exception) {
            state.deadline = 0
            state.retryAt = now + 2000L
        }
    }

    override fun onDisable() {
        fun stopOnMain() {
            running = false
            generation++
            handler.removeCallbacks(sweep)
            captured.keys.toList().forEach { view ->
                runCatching { invokeJs(view, STOP_JS, ValueCallback<String> { }) }
            }
            captured.clear()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) stopOnMain()
        else handler.post { stopOnMain() }
    }
}

