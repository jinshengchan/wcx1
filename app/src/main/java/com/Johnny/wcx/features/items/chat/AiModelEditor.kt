package com.Johnny.wcx.features.items.chat

import com.Johnny.wcx.siwc.SiwcEntry
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.Johnny.wcx.activity.settings.ai.*
import com.Johnny.wcx.ui.dashboard.WcxIcons
import com.Johnny.wcx.features.ai.*
import com.Johnny.wcx.utils.android.copyToClipboard
import com.Johnny.wcx.utils.android.showToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/** Keep edits local until Save. No automatic URL probes, clipboard reads or provider writes. */
private class OptionsForm(value: AiServiceOptions) {
    var timeout by mutableStateOf(value.timeoutSeconds?.toString().orEmpty())
    var headers by mutableStateOf(value.headers)
    var topP by mutableStateOf(value.topP?.toString().orEmpty())
    var seed by mutableStateOf(value.seed?.toString().orEmpty())
    var stop by mutableStateOf(value.stop.joinToString("\n"))
    var presence by mutableStateOf(value.presencePenalty?.toString().orEmpty())
    var frequency by mutableStateOf(value.frequencyPenalty?.toString().orEmpty())
    var jsonMode by mutableStateOf(value.jsonMode)
    var temperature by mutableStateOf(value.temperature?.toString().orEmpty())
    var limit by mutableStateOf(value.maxTokens?.toString().orEmpty())
    var favorites by mutableStateOf(value.favorites)

    fun build() = AiServiceOptions(
        favorites, timeout.trim().ifBlank { null }?.toInt(), headers.trim(),
        topP.trim().ifBlank { null }?.toDouble(), seed.trim().ifBlank { null }?.toInt(),
        stop.lines().filter { it.isNotEmpty() }, presence.trim().ifBlank { null }?.toDouble(),
        frequency.trim().ifBlank { null }?.toDouble(), jsonMode,
        temperature.trim().ifBlank { null }?.toDouble(), limit.trim().ifBlank { null }?.toInt(),
    ).checked()
}

@Composable
private fun AdvancedOptions(form: OptionsForm, protocol: AiWireProtocol, onHeadersChanged: () -> Unit, changed: () -> Unit) {
    @Composable
    fun field(label: String, value: String, update: (String) -> Unit) =
        OutlinedTextField(value, { update(it.take(20)); changed() }, Modifier.fillMaxWidth(),
            label = { Text(label) }, singleLine = true)

    AiHint("留空沿用原设置。带自定义请求头时必须使用 HTTPS。")
    field("响应超时（5–180 秒）", form.timeout) { form.timeout = it }
    OutlinedTextField(form.headers, { form.headers = it.take(2048); onHeadersChanged(); changed() }, Modifier.fillMaxWidth(),
        label = { Text("请求头（可选）") }, minLines = 2, maxLines = 5,
        visualTransformation = PasswordVisualTransformation(),
        supportingText = { AiHint("每行 X-名称: 值。支持 OpenAI-Organization、OpenAI-Project、HTTP-Referer。不可覆盖鉴权或路由。") })
    if (protocol != AiWireProtocol.CHAT) {
        AiHint("采样微调仅对 Chat Completions 生效；更换协议不会清除已保存的微调值。")
        return
    }
    AiHint("Chat 微调 · 工具和档案已指定的温度与输出上限优先。")
    field("温度（0–2）", form.temperature) { form.temperature = it }
    field("输出上限（1–4000000）", form.limit) { form.limit = it }
    field("Top P（0–1）", form.topP) { form.topP = it }
    field("随机种子（整数）", form.seed) { form.seed = it }
    field("存在惩罚（-2 至 2）", form.presence) { form.presence = it }
    field("频率惩罚（-2 至 2）", form.frequency) { form.frequency = it }
    OutlinedTextField(form.stop, { form.stop = it.take(324); changed() }, Modifier.fillMaxWidth(),
        label = { Text("停止词 · 每行一个，最多 4 个") }, maxLines = 4)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("要求 JSON 输出", Modifier.weight(1f))
        Switch(form.jsonMode, { form.jsonMode = it; changed() })
    }
    AiHint("仅适合要求返回 JSON 的模型与任务。可能影响普通回复；工具调用不会强制此格式。")
}

private data class Probe(val label: String, val ok: Boolean)

@Composable
internal fun AiModelEditor(
    profile: ReplyProfiles.Provider?,
    usage: String?,
    initial: AiServicePreset?,
    onPreset: (AiServicePreset) -> Unit,
    onChatGpt: (SiwcEntry.Page) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val default = initial ?: AiServiceCatalog.presets.first()
    var name by remember { mutableStateOf(profile?.name ?: default.label) }
    var url by remember { mutableStateOf(profile?.url ?: default.url) }
    var key by remember { mutableStateOf(profile?.key.orEmpty()) }
    var model by remember { mutableStateOf(profile?.model ?: default.suggestion) }
    var protocol by remember { mutableStateOf(profile?.protocol ?: default.protocol) }
    var form by remember { mutableStateOf(OptionsForm(profile?.options ?: AiServiceOptions())) }
    var models by remember { mutableStateOf(profile?.models.orEmpty()) }
    var protocolMenu by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(model.isBlank()) }
    var importing by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var probe by remember { mutableStateOf<Probe?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(profile == null) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    val preset = remember(url) { AiServiceCatalog.match(url) }
    val proposed = remember(url) { AiServiceCatalog.detect(url) }

    val allowAccount = profile == null && initial?.label == "OpenAI" && preset == initial &&
        (protocol == AiWireProtocol.CHAT || protocol == AiWireProtocol.RESPONSES)
    var accountMode by remember(allowAccount) { mutableStateOf(false) }

    fun changed() {
        dirty = true; revision++; error = ""; probe = null
    }

    fun updateUrl(value: String) {
        val origin = AiServiceCatalog.origin(value)
        if (origin == null || origin != AiServiceCatalog.origin(url)) {
            key = ""; form.headers = ""; form.favorites = emptyList()
        }
        url = value
        models = emptyList()
        changed()
    }

    fun request(test: Boolean) {
        if (busy || accountMode) return
        val options = runCatching { form.build() }.getOrNull()
        if (options == null) {
            error = "请检查高级参数和请求头格式"; return
        }
        val snapshot = ReplyProfiles.Provider("", name, url.trim(), key.trim(), model.trim(), models, protocol, options)
        val version = revision
        probe = null; busy = true; error = ""
        scope.launch {
            val start = SystemClock.elapsedRealtime()
            try {
                val wire = snapshot.protocol
                val note = if (test) {
                    val response = SmartReplyClient.requestReply(
                        snapshot, listOf("user" to "请只回复 OK"), SmartReplyClient.Owner.TEST,
                    )
                    val answer = if (wire == AiWireProtocol.CHAT) {
                        Json.parseToJsonElement(response).jsonObject["choices"]?.jsonArray?.firstOrNull()
                            ?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                    } else wire.parse(response).text
                    if (answer.isNullOrBlank()) throw SmartReplyClient.Failure("模型没有返回有效文本")
                    "模型测试通过"
                } else {
                    val endpoint = wire.endpoint(snapshot.url, models = true)
                    val req = options.configure(wire.request(endpoint, snapshot.key), endpoint.isHttps).build()
                    val list = wire.modelIds(SmartReplyClient.request(req, SmartReplyClient.Owner.MODELS,
                        options.timeoutSeconds?.times(1000)))
                    if (list.isEmpty()) throw SmartReplyClient.Failure("未返回模型，可手动填写")
                    if (version == revision) {
                        models = list
                        selecting = true
                        dirty = true
                    }
                    "读取到 " + list.size + " 个模型"
                }
                if (version == revision) probe = Probe(note + " · " + (SystemClock.elapsedRealtime() - start) + " ms", true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (version == revision) probe = Probe(SmartReplyClient.errorText(e), false)
            } finally { busy = false }
        }
    }

    val credentials = (key.isNotBlank() || protocol == AiWireProtocol.OLLAMA) && url.isNotBlank()
    val actions = (form.favorites + listOfNotNull(preset?.suggestion, preset?.vision) + models)
        .filter(String::isNotBlank).distinct()
    val picked = model.trim()
    val scroll = rememberScrollState()
    val accountScroll = rememberScrollState()
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(if (accountMode) accountScroll else scroll)
            .padding(top = 8.dp, bottom = 16.dp)) editor@{
            if (allowAccount) {
                OpenAiAuthTabs(accountMode, enabled = !busy) { if (!busy) accountMode = it }
            }
            if (accountMode) {
                ChatGptAccountPanel(onChatGpt)
                return@editor
            }
            if (usage != null) AiHint("使用范围：" + usage + "。其他账号若共用也会受影响。")
            AiHeading("连接配置") {
                ModelBadge(when { busy -> "请求中"; dirty -> "未保存"; else -> "已保存" },
                    when { busy -> AiTint.BLUE; dirty -> AiTint.ORANGE; else -> AiTint.GREEN })
            }
            ModelCard {
                ModelField("配置名称", name, "输入配置名称") { name = it.take(40); changed() }
                AiDivider(0.dp)
                ModelField("接口地址", url, "https://…") { updateUrl(it.take(1024)) }
                AiDivider(0.dp)
                ModelField(if (protocol == AiWireProtocol.OLLAMA) "API Key（本地可留空）" else "API Key",
                    key, "输入你的 API Key", secret = true) { key = it; models = emptyList(); changed() }
            }
            val endpoint = runCatching { protocol.endpoint(url, picked.ifBlank { "model" }) }.getOrNull()
            if (endpoint == null && url.isNotBlank()) AiHint("请检查接口地址。完整路径可在末尾加 #。")
            AiHeading("默认模型")
            ModelCard {
                ModelRow("选择模型", picked.ifEmpty { "连接成功后可读取模型，也可手动填写" },
                    WcxIcons.Cpu, compact = true) { selecting = !selecting }
                if (selecting) {
                    AiDivider(0.dp)
                    ModelField("默认模型名称", model, "手动填写模型名称") { model = it.take(180); changed() }
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        var picking by remember { mutableStateOf(false) }
                        Box(Modifier.weight(1f)) {
                            TextButton(enabled = actions.isNotEmpty(), onClick = { picking = true }) {
                                Text("收藏、建议与可用模型（" + actions.size + "） ▾")
                            }
                            DropdownMenu(expanded = picking, onDismissRequest = { picking = false }) {
                                actions.forEach { id ->
                                    DropdownMenuItem(text = { Text((if (id in form.favorites) "★ " else "") + id) },
                                        onClick = { model = id; picking = false; changed() })
                                }
                            }
                        }
                        TextButton(enabled = picked.isNotBlank(), onClick = {
                            if (picked in form.favorites) form.favorites -= picked
                            else if (form.favorites.size < 40) form.favorites += picked
                            else { error = "最多收藏 40 个模型"; return@TextButton }
                            changed()
                        }) { Text(if (picked in form.favorites) "★ 取消收藏" else "☆ 收藏") }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            AiAction(if (busy) "请求中…" else "测试连接", Modifier.fillMaxWidth(), WcxIcons.RefreshCcw,
                enabled = !busy && credentials, onClick = { request(false) })
            AiHint("测试连接只读取模型列表，不发送聊天内容。", Modifier.padding(vertical = 6.dp))
            probe?.let { Text(it.label, color = if (it.ok) AiTint.GREEN.ink else MaterialTheme.colorScheme.error) }
            AiAction("发送测试消息", Modifier.fillMaxWidth(), WcxIcons.MessagesSquare,
                enabled = !busy && credentials && picked.isNotBlank() && AiConfig.isMasterEnabled,
                secondary = true, onClick = { request(true) })
            AiHint("仅发送固定文字「请只回复 OK」，不发送聊天记录。可能计费，须开启 AI 助手。", Modifier.padding(vertical = 6.dp))
            AiHeading("预设与协议")
            ModelCard {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box {
                        OutlinedButton(onClick = { catalog = true }, modifier = Modifier.fillMaxWidth()) {
                            Text((preset?.label ?: "自定义服务") + "  ▾   ·   选择预设")
                        }
                        DropdownMenu(expanded = catalog, onDismissRequest = { catalog = false }) {
                            AiServiceCatalog.presets.forEach { item ->
                                DropdownMenuItem(text = { Text(item.label) }, onClick = {
                                    updateUrl(item.url); name = item.label; model = item.suggestion
                                    protocol = item.protocol; catalog = false; selecting = model.isBlank(); onPreset(item)
                                })
                            }
                        }
                    }
                    AiHint("预设仅供参考。更换地址的协议、域名或端口会清空密钥、请求头和收藏。")
                    Box {
                        TextButton(onClick = { protocolMenu = true }) { Text("协议：" + protocol.label + " ▾") }
                        DropdownMenu(expanded = protocolMenu, onDismissRequest = { protocolMenu = false }) {
                            AiWireProtocol.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                    protocol = option; models = emptyList(); protocolMenu = false; changed()
                                })
                            }
                        }
                    }
                    if (proposed != null && proposed != protocol) {
                        TextButton(onClick = { protocol = proposed; models = emptyList(); changed() }) {
                            Text("按地址识别为：" + proposed.label + " · 采用")
                        }
                    }
                    AiHint(if (endpoint == null) "请检查接口地址。完整路径可在末尾加 #。"
                        else "请求地址：" + endpoint + "。完整路径可在末尾加 #。")
                }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { advanced = !advanced }) { Text(if (advanced) "收起高级参数" else "高级参数与请求头 ▾") }
                if (advanced) AdvancedOptions(form, protocol, { models = emptyList() }, ::changed)
                HorizontalDivider(color = AiTone.line)
                AiHint("导出不包含密钥、请求头、自定义地址和授权。导入仅填入新配置，不绑定、不联网。")
                Row {
                    if (profile == null) TextButton(onClick = { importing = !importing }) { Text("导入模板") }
                    TextButton(onClick = {
                        val encoded = runCatching { AiTemplate(name, url, protocol, model, form.build()).encode() }.getOrNull()
                        if (encoded == null) error = "请检查高级参数"
                        else { copyToClipboard(encoded); showToast("已复制脱敏模板") }
                    }) { Text("复制模板") }
                }
                if (importing) {
                    OutlinedTextField(importText, { importText = it.take(32769) }, Modifier.fillMaxWidth(),
                        label = { Text("粘贴配置 JSON") }, maxLines = 4, visualTransformation = PasswordVisualTransformation())
                    TextButton(onClick = {
                        val data = runCatching { AiTemplate.decode(importText) }.getOrNull()
                        if (data == null) { error = "格式或参数无效，请检查模板"; return@TextButton }
                        name = data.name; url = data.url; protocol = data.protocol; model = data.model
                        form = OptionsForm(data.options); key = ""; models = emptyList()
                        selecting = model.isBlank()
                        onPreset(AiServiceCatalog.match(url) ?: AiServicePreset("自定义兼容服务", "", ""))
                        importText = ""; importing = false; changed()
                        showToast("已填入，请核实地址并重新输入密钥")
                    }) { Text("填入并检查") }
                }
                if (profile != null) TextButton(onClick = onDelete, enabled = !busy) {
                    Text("删除此配置", color = MaterialTheme.colorScheme.error)
                }
            }
        }
        if (!accountMode) {
            if (error.isNotBlank()) Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("取消") }
                Button(modifier = Modifier.weight(2f), enabled = !busy, onClick = {
                    if (accountMode || busy) return@Button
                    try {
                        ReplyProfiles.save(profile?.id, name, url, key, model, models, protocol, form.build())
                        AIAutoReply.cancelPending()
                        SmartReplyClient.cancel(SmartReplyClient.Owner.MANUAL)
                        onSaved()
                    } catch (e: Exception) {
                        error = if (e is IllegalArgumentException) "检查名称、模型和高级参数；最多 8 份配置"
                            else SmartReplyClient.errorText(e)
                    }
                }) { Text("保存") }
            }
        }
    }
}
