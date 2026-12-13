package com.Johnny.wcx.features.items.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.features.api.ui.WeChatInputBarApi
import com.Johnny.wcx.features.api.ui.WeCurrentConversationApi
import com.Johnny.wcx.features.core.SwitchFeature
import com.Johnny.wcx.features.items.chat.TranslateSupport.Engine
import com.Johnny.wcx.features.items.chat.TranslateSupport.Lang
import com.Johnny.wcx.features.items.chat.TranslateSupport.Session
import com.Johnny.wcx.preferences.WePrefs.Companion.prefOption
import com.Johnny.wcx.utils.android.runOnUiThread
import com.Johnny.wcx.utils.android.showToast
import com.tencent.mm.pluginsdk.ui.chat.ChatFooter
import java.lang.ref.WeakReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Preserve the existing keys, including the historical "中文" fallback. Only explicit settings
// actions write these; a language selected inside an individual translation is never persisted.
private var engineValue by prefOption("msg_translate_engine", 0)
private var messageTarget by prefOption("msg_translate_target_lang", "中文")
private var draftTarget by prefOption("input_translate_target_lang", "中文")

internal fun showTranslationSettings(context: ComponentActivity) {
    showTranslationSurface(context, fullScreen = true) { dismiss ->
        var engine by remember { mutableStateOf(Engine.fromValue(engineValue)) }
        var messageLang by remember { mutableStateOf(Lang.fromLabel(messageTarget)) }
        var draftLang by remember { mutableStateOf(Lang.fromLabel(draftTarget)) }
        var messageEnabled by remember { mutableStateOf(MessageTranslate.configuredEnabled) }
        var draftEnabled by remember { mutableStateOf(InputBarTranslate.configuredEnabled) }
        fun toggle(feature: SwitchFeature, next: Boolean): Boolean {
            val reason = if (next) feature.unavailableReason else null
            if (reason != null) showToast(context, reason)
            else if (feature.onBeforeToggle(next, context)) feature.applyToggle(next)
            return feature.configuredEnabled
        }
        TranslationSettingsPanel(
            engine, messageEnabled, draftEnabled, messageLang, draftLang,
            onEngineChange = { engineValue = it.value; engine = it },
            onMessageEnabled = { messageEnabled = toggle(MessageTranslate, it) },
            onDraftEnabled = { draftEnabled = toggle(InputBarTranslate, it) },
            onMessageLangChange = { messageTarget = it.label; messageLang = it },
            onDraftLangChange = { draftTarget = it.label; draftLang = it },
            onDismiss = dismiss,
        )
    }
}

/** The footer, window and conversation must all belong to the same open editor. */
internal class TranslationTarget(
    val anchor: View,
    val session: Session,
    val draft: ChatFooter?,
) {
    private val talker = WeCurrentConversationApi.value
    private val window = anchor.windowToken

    fun authorized(): Boolean = runCatching {
        Engine.fromValue(engineValue) == session.engine && TranslateSupport.isCurrent(session)
    }.getOrDefault(false)

    fun current(authorized: Boolean = authorized()): Boolean = authorized &&
        window != null && anchor.isAttachedToWindow && anchor.windowToken === window &&
        WeCurrentConversationApi.value == talker &&
        if (draft == null) MessageTranslate.isEnabled else InputBarTranslate.available(draft)

    fun read(): String? = runCatching { draft?.lastText }.getOrNull()

    fun replace(expected: String, replacement: String): Boolean {
        val footer = draft ?: return false
        if (!current() || read() != expected) return false
        return runCatching { footer.lastText = replacement; read() == replacement }.getOrDefault(false)
    }
}

private var activeTranslation: WeakReference<TranslationRequest>? = null

internal fun cancelTranslation(draft: Boolean) {
    fun cancel() {
        activeTranslation?.get()?.takeIf { it.isDraft == draft }?.expire()
        if (draft) TranslationUndo.dismissActive()
    }
    if (Looper.myLooper() == Looper.getMainLooper()) cancel() else runOnUiThread { cancel() }
}

internal fun showTranslation(context: Context, anchor: View, original: String, draft: ChatFooter? = null) {
    val session = runCatching { TranslateSupport.session(Engine.fromValue(engineValue)) }.getOrElse {
        showToast(context, (it as? IllegalStateException)?.message ?: "翻译服务未配置")
        return
    }
    val target = TranslationTarget(anchor, session, draft)
    val provider = if (session.engine == Engine.AI) {
        val selected = AiConfig.selection(AiConfig.Purpose.TOOLS)
        if (selected == null || selected.id != session.modelId || selected.account != session.account ||
            selected.endpointHost != session.host
        ) {
            showToast(context, "账号或工具模型已变化，请重新打开翻译")
            return
        }
        "AI 工具模型 · " + selected.providerName.ifBlank { selected.model }.take(40)
    } else session.engine.label
    val language = Lang.fromLabel(if (draft == null) messageTarget else draftTarget)
    showTranslationBottomSheet(context) { dismiss ->
        val scope = rememberCoroutineScope()
        val request = remember { TranslationRequest(scope, target, original, language) }
        DisposableEffect(request) {
            request.start()
            onDispose { request.close() }
        }
        // Config edits and account switches need not generate input events. Check while this
        // sheet exists, outside the UI thread for the potentially large AI profile selection.
        LaunchedEffect(request) {
            while (isActive) {
                delay(1_000)
                val authorized = withContext(Dispatchers.Default) { target.authorized() }
                if (!request.inspect(authorized)) break
            }
        }
        val shown = request.state
        TranslationPanel(
            original = shown.original,
            language = shown.language,
            engineLabel = provider,
            engineHost = session.host,
            phase = shown.phase,
            translated = shown.translated,
            feedback = shown.feedback,
            draft = request.isDraft,
            onLanguageChange = { request.select(it) },
            onTranslate = { request.confirm(shown) },
            onPrimaryResult = { if (request.accept(shown)) dismiss() },
            onDismiss = { request.close(); dismiss() },
            canReloadDraft = shown.canReload,
        )
    }
}

private data class TranslationState(
    val original: String,
    val language: Lang,
    val phase: TranslationPanelPhase = TranslationPanelPhase.Ready,
    val translated: String? = null,
    val feedback: String? = null,
    val canReload: Boolean = false,
)

/** Main-thread state of one sheet. A callback is valid only for the precise snapshot the user saw. */
private class TranslationRequest(
    val scope: CoroutineScope,
    val target: TranslationTarget,
    original: String,
    language: Lang,
) : View.OnAttachStateChangeListener, WeChatInputBarApi.IInputBarListener {
    var state by mutableStateOf(TranslationState(original, language))
        private set
    val isDraft = target.draft != null
    private var flight: Job? = null
    private var closed = false
    private var writing = false

    fun start() {
        activeTranslation?.get()?.expire()
        activeTranslation = WeakReference(this)
        target.anchor.addOnAttachStateChangeListener(this)
        if (isDraft) {
            TranslationUndo.dismissActive()
            WeChatInputBarApi.addListener(this)
        }
        inspect()
    }

    fun close() {
        if (closed) return
        closed = true
        flight?.cancel()
        target.anchor.removeOnAttachStateChangeListener(this)
        if (isDraft) WeChatInputBarApi.removeListener(this)
        if (activeTranslation?.get() === this) activeTranslation = null
    }

    fun expire() {
        close()
        state = TranslationState("", state.language, TranslationPanelPhase.Stale, feedback = "账号、会话或翻译设置已变化，请重新打开翻译。")
    }

    override fun onViewAttachedToWindow(v: View) = Unit
    override fun onViewDetachedFromWindow(v: View) = expire()
    override fun onTextChanged(chatFooter: ChatFooter, text: String) {
        if (!closed && !writing && chatFooter === target.draft && text != state.original) draftChanged()
    }

    private fun draftChanged() {
        flight?.cancel()
        state = TranslationState("", state.language, TranslationPanelPhase.Stale,
            feedback = "草稿已改动，译文未写入。", canReload = true)
    }

    fun inspect(authorized: Boolean = target.authorized()): Boolean {
        if (closed) return false
        if (!target.current(authorized)) expire()
        else if (isDraft && !state.canReload && target.read() != state.original) draftChanged()
        return !closed
    }

    fun select(next: Lang) {
        if (!inspect() || state.canReload || next == state.language) return
        flight?.cancel()
        state = TranslationState(state.original, next)
    }

    fun confirm(shown: TranslationState) {
        if (!inspect() || shown !== state) return
        if (shown.canReload) {
            val newText = target.read()
            state = if (newText.isNullOrBlank()) shown.copy(feedback = "当前草稿为空，请继续编辑。")
            else TranslationState(newText, shown.language)
            return // New local preview only. A separate confirmation is always required.
        }
        if (shown.phase != TranslationPanelPhase.Ready && shown.phase != TranslationPanelPhase.Error) return
        val loading = shown.copy(phase = TranslationPanelPhase.Loading, feedback = null)
        state = loading
        flight = scope.launch {
            if (!inspect() || state !== loading) return@launch
            val result = TranslateSupport.translate(shown.original, target.session, shown.language)
            if (!isActive || !inspect() || state !== loading) return@launch
            state = result.fold(
                onSuccess = { loading.copy(phase = TranslationPanelPhase.Result, translated = it) },
                onFailure = { loading.copy(phase = TranslationPanelPhase.Error, feedback = it.message ?: "翻译失败，请重试") },
            )
        }
    }

    fun accept(shown: TranslationState): Boolean {
        if (shown.phase != TranslationPanelPhase.Result || !inspect() || shown !== state) return false
        val text = shown.translated ?: return false
        if (!isDraft) {
            val copied = runCatching {
                target.anchor.context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("译文", text))
            }.isSuccess
            state = shown.copy(feedback = if (copied) "已复制译文" else "复制失败，请重试")
            return false
        }
        writing = true
        val replaced = try { target.replace(shown.original, text) } finally { writing = false }
        if (!replaced) {
            draftChanged()
            return false
        }
        close()
        TranslationUndo.offer(target, shown.original, text)
        return true
    }
}
