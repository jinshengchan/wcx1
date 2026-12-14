package com.Johnny.wcx.features.items.chat

import com.Johnny.wcx.siwc.SiwcEntry
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.Johnny.wcx.activity.settings.ai.*
import com.Johnny.wcx.features.ai.AiServiceCatalog
import com.Johnny.wcx.features.ai.AiServicePreset
import com.Johnny.wcx.ui.dashboard.WcxIcons
import com.composables.icons.materialsymbols.MaterialSymbols
import com.composables.icons.materialsymbols.outlined.Key
import com.composables.icons.materialsymbols.outlined.Open_in_new
import com.composables.icons.materialsymbols.outlined.Smart_toy

// Preserve the design's status colours on a dark surface without changing the host theme.
private val AiTint.modelInk: Color @Composable get() =
    if (AiTone.panel.luminance() >= .35f) ink else when (this) {
        AiTint.BLUE -> Color(0xFFB4CBF2)
        AiTint.ORANGE -> Color(0xFFF2CE8A)
        else -> AiTone.accent
    }

private val AiTint.modelBackground: Color @Composable get() =
    if (AiTone.panel.luminance() >= .35f) background else when (this) {
        AiTint.BLUE -> Color(0xFF4768A9).copy(alpha = .32f)
        AiTint.ORANGE -> Color(0xFF8E672A).copy(alpha = .28f)
        else -> AiTone.accent.copy(alpha = .13f)
    }

@Composable
internal fun ModelBadge(label: String, tint: AiTint) {
    Text(label, Modifier.background(tint.modelBackground, RoundedCornerShape(7.dp))
        .padding(horizontal = 7.dp, vertical = 3.dp), color = tint.modelInk,
        fontSize = 11.sp, lineHeight = 16.sp)
}

/** Only a preset or a profile ID enters navigation. Drafts and credentials stay inside the editor. */
internal sealed class ModelPage(val title: String) {
    data object Overview : ModelPage("模型管理")
    data object Providers : ModelPage("选择服务商")
    data class Add(val preset: AiServicePreset) : ModelPage("${preset.label} 配置")
    data class Edit(val id: String) : ModelPage("编辑服务配置")

    fun parent(): ModelPage? = when (this) {
        Overview -> null
        is Add -> Providers
        Providers, is Edit -> Overview
    }
}

@Composable
internal fun ModelCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(19.dp), color = AiTone.panel,
        contentColor = AiTone.ink, border = BorderStroke(1.dp, AiTone.line)) {
        Column(content = content)
    }
}

@Composable
internal fun ModelRow(
    title: String, subtitle: String?, icon: ImageVector, badge: String? = null,
    compact: Boolean = false, enabled: Boolean = true, accent: Boolean = false, onClick: () -> Unit,
) {
    val color = if (compact || accent) AiTint.GREEN else AiTint.BLUE
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)
        .heightIn(min = if (subtitle == null) 48.dp else if (compact) 62.dp else 69.dp)
        .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(if (compact) 30.dp else 36.dp).background(color.modelBackground, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(18.dp), color.modelInk)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = if (compact) 14.sp else 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
            if (subtitle != null)
                Text(subtitle, fontSize = if (compact) 12.sp else 13.sp, lineHeight = 18.sp, color = AiTone.hint)
        }
        if (badge != null) ModelBadge(badge, AiTint.BLUE)
        if (enabled) Icon(WcxIcons.ChevronRight, null, Modifier.size(16.dp), AiTone.hint)
    }
}

@Composable
internal fun ModelOverviewCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp), color = AiTone.panel,
        contentColor = AiTone.ink, border = BorderStroke(1.dp, AiTone.line)) { Column(content = content) }
}

@Composable
internal fun ModelOverviewHeading(title: String, detail: String? = null, add: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = if (add == null) 36.dp else 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f).padding(end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(1.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.semantics { heading() }, fontSize = 18.sp, lineHeight = 24.sp,
                fontWeight = FontWeight.Bold, color = AiTone.ink)
            if (detail != null) Text(detail, fontSize = 12.sp, lineHeight = 18.sp, color = AiTone.hint)
        }
        if (add != null) {
            OutlinedButton(onClick = add, shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, AiTint.GREEN.ink),
                contentPadding = PaddingValues(horizontal = 13.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = AiTint.GREEN.ink)) {
                Text("＋ 添加服务", fontSize = 13.sp, lineHeight = 20.sp)
            }
        }
    }
}

@Composable
internal fun ModelOverviewDivider() =
    HorizontalDivider(Modifier.fillMaxWidth().padding(horizontal = 14.dp), color = AiTone.line)

@Composable
internal fun ModelOverviewService(title: String, model: String, mark: ModelServiceMark, badge: String, open: () -> Unit) {
    val dark = AiTone.panel.luminance() < .35f
    val icon = when (mark) {
        ModelServiceMark.CHATGPT_SIGN_IN -> ModelServiceVectors.chatGpt(onDarkSurface = dark)
        ModelServiceMark.DEEPSEEK_API -> ModelServiceVectors.deepSeek
        ModelServiceMark.GENERIC_API -> MaterialSymbols.Outlined.Key
    }
    // Use the supplier's own fill; the theme tints only our generic icon.
    val tint = if (mark == ModelServiceMark.GENERIC_API) AiTone.ink else Color.Unspecified
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = open).heightIn(min = 54.dp)
        .padding(horizontal = 16.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(15.dp)) {
        Icon(icon, null, Modifier.size(24.dp), tint)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
            Text(model, fontSize = 12.sp, lineHeight = 17.sp, color = AiTone.hint, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val fill = if (dark) AiTone.accent else AiTint.GREEN.background
        Surface(shape = RoundedCornerShape(7.dp), color = fill, contentColor = if (dark) AiTone.onAccent else AiTint.GREEN.ink) {
            Text(badge, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
internal fun ModelAssignmentRow(
    title: String, provider: String, model: String?, icon: ImageVector, enabled: Boolean, onClick: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 48.dp).padding(horizontal = 15.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(20.dp), AiTone.ink)
        Text(title, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
        Column(Modifier.weight(.58f), horizontalAlignment = Alignment.End) {
            Text(provider, fontSize = if (provider == "ChatGPT · 上次保存") 10.sp else 12.sp, lineHeight = 16.sp, color = AiTone.hint, maxLines = 2,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
            if (model != null) Text(model, fontSize = 11.sp, lineHeight = 15.sp, color = AiTone.hint,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
        }
        Icon(WcxIcons.ChevronRight, null, Modifier.size(15.dp), AiTone.hint)
    }
}

@Composable
internal fun ModelProviderPicker(onSelect: (AiServicePreset) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AiHint("先选服务商，再填写对应的认证信息。")
        ModelCard {
            @Composable
            fun provider(label: String, summary: String, icon: ImageVector, title: String = label) {
                val item = AiServiceCatalog.presets.first { it.label == label }
                ModelRow(title, summary, icon, accent = label == "OpenAI") { onSelect(item) }
                AiDivider(0.dp)
            }
            provider("OpenAI", "API Key · ChatGPT 账号登录", MaterialSymbols.Outlined.Open_in_new)
            provider("DeepSeek", "DeepSeek API / 兼容接口", WcxIcons.MessagesSquare)
            provider("Anthropic", "Claude · Messages API", WcxIcons.Folder)
            provider("Gemini", "Gemini API", WcxIcons.ListChecks, "Google Gemini")
            provider("本地 Ollama", "连接本地模型服务", MaterialSymbols.Outlined.Smart_toy, "Ollama")
            ModelRow("自定义兼容服务", "OpenAI 兼容接口 · 自定义地址", MaterialSymbols.Outlined.Key) {
                onSelect(AiServicePreset("自定义兼容服务", "", ""))
            }
        }
        AiHint("选择服务商不会修改已保存的配置或当前模型。其他服务可在自定义兼容服务中选择预设。")
    }
}

@Composable
internal fun OpenAiAuthTabs(account: Boolean, enabled: Boolean, select: (Boolean) -> Unit) {
    AiHint("选择一种认证方式来连接 OpenAI。")
    AiHeading("认证方式", compact = true)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(AiTone.quiet).padding(4.dp)
        .selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        listOf("API Key", "ChatGPT 账号登录").forEachIndexed { i, label ->
            val active = account == (i == 1)
            Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                .then(if (active) Modifier.background(if (AiTone.quiet.luminance() < .35f) AiTone.accent.copy(alpha = .23f) else AiTint.GREEN.background) else Modifier)
                .selectable(active, enabled = enabled, role = Role.Tab, onClick = { select(i == 1) })
                .heightIn(min = 40.dp).padding(horizontal = 4.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                Text(label, color = if (active) AiTint.GREEN.ink else AiTone.hint, textAlign = TextAlign.Center,
                    fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    AiHint(if (account) "在 WCX1 独立应用中授权，不需要填写 API Key。" else "API 用量独立计费，不使用 ChatGPT 会员额度。",
        Modifier.padding(top = 8.dp))
}

/** Only navigation crosses the app boundary; there is no credential or account state here. */
@Composable
internal fun ChatGptAccountPanel(open: (SiwcEntry.Page) -> Unit) {
    AiHeading("ChatGPT 账号") { ModelBadge("独立授权", AiTint.GREEN) }
    ModelCard {
        @Composable
        fun detail(label: String, detail: String) {
            Row(Modifier.fillMaxWidth().heightIn(min = 46.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(detail, Modifier.weight(1f), textAlign = TextAlign.End, fontSize = 13.sp,
                    lineHeight = 19.sp, color = AiTone.hint)
            }
        }
        detail("默认模型", "测试连接后选择并保存")
        AiDivider(0.dp)
        detail("使用额度", "ChatGPT 套餐或点数")
        AiDivider(0.dp)
        detail("使用范围", "仅手动回复")
    }
    Spacer(Modifier.height(14.dp))
    AiAction("打开账号与授权", Modifier.fillMaxWidth(), MaterialSymbols.Outlined.Open_in_new) {
        open(SiwcEntry.Page.ACCOUNT)
    }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = { open(SiwcEntry.Page.CONNECTION) }, modifier = Modifier.weight(1f)) { Text("测试连接") }
        OutlinedButton(onClick = { open(SiwcEntry.Page.SAMPLE) }, modifier = Modifier.weight(1f)) { Text("发送测试消息") }
    }
    AiHint("测试连接后，选择模型并点「保存为默认模型」。仅保存在独立应用，测试消息需另行确认。", Modifier.padding(top = 8.dp))
    AiHint("保存默认模型后，在「模型管理 → 手动使用 → 智能回复」选择「ChatGPT 账号」，长按普通文本点「智能回复」。", Modifier.padding(top = 8.dp))
}

@Composable
internal fun ModelField(
    title: String, value: String, placeholder: String, secret: Boolean = false, onValue: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
        val shape = RoundedCornerShape(9.dp)
        androidx.compose.foundation.text.BasicTextField(
            value = value, onValueChange = onValue,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = title },
            textStyle = LocalTextStyle.current.copy(color = AiTone.ink, fontSize = 14.sp, lineHeight = 20.sp),
            singleLine = true, cursorBrush = SolidColor(AiTone.accent),
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { input ->
                Box(Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(shape)
                    .background(AiTone.backdrop).border(1.dp, AiTone.line, shape).padding(horizontal = 10.dp, vertical = 7.dp),
                    contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) AiHint(placeholder)
                    input()
                }
            })
    }
}
