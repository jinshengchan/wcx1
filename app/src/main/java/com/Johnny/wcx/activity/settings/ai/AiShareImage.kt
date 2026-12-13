package com.Johnny.wcx.activity.settings.ai

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.Johnny.wcx.features.ai.AiConfig
import com.Johnny.wcx.utils.android.showToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AiShareImageButton(context: Context, account: String, title: String, text: String,
    subtitle: String = "", canShare: () -> Boolean = { true }) {
    val scope = rememberCoroutineScope()
    var expanded by remember(account, title, text, subtitle) { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var style by remember { mutableStateOf(AiShareImage.Style.CLASSIC) }
    fun authorized() = AiConfig.isMasterEnabled && AiConfig.account() == account && canShare()
    TextButton(enabled = text.isNotBlank() && !writing, onClick = {
        if (authorized()) expanded = true
    }) { Text(if (writing) "正在保存…" else "预览与分享长图") }
    if (!expanded) return
    key(account, title, text, subtitle, style) {
        var preview by remember { mutableStateOf<Bitmap?>(null) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                if (!authorized()) { expanded = false; return@LaunchedEffect }
                val rendered = withContext(Dispatchers.Default) {
                    AiShareImage.render(title, subtitle, text, style, preview = true)
                }
                if (authorized()) preview = rendered else expanded = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) { failed = true }
        }

        fun save(share: Boolean) {
            if (!authorized() || writing || preview == null) return
            val selectedStyle = style
            writing = true
            scope.launch {
                try {
                    val uri = withContext(Dispatchers.IO) {
                        AiShareImage.save(context, title, subtitle, text, selectedStyle, ::authorized)
                    }
                    expanded = false
                    if (authorized() && share) {
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/png"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri("AI 长图", uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "分享 AI 长图")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } else if (authorized()) showToast(context, "已保存至相册 WCX")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    showToast(context, "无法保存或打开长图分享")
                } finally {
                    writing = false
                }
            }
        }
        AlertDialog(
            onDismissRequest = { if (!writing) expanded = false },
            title = { Text("长图预览") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AiShareImage.Style.entries.forEach { item ->
                            FilterChip(selected = style == item, enabled = !writing,
                                onClick = { style = item }, label = { Text(item.label) })
                        }
                    }
                    AiHint("预览不写入相册。分享前请核对内容，在系统面板选择接收人。")
                    val bitmap = preview
                    if (bitmap == null) AiHint(if (failed) "预览失败，请换一个样式" else "正在生成预览…")
                    else Column(Modifier.heightIn(max = 330.dp).verticalScroll(rememberScrollState())) {
                        Image(bitmap.asImageBitmap(), contentDescription = style.label + "预览",
                            modifier = Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height))
                    }
                }
            },
            dismissButton = { TextButton(enabled = !writing, onClick = { expanded = false }) { Text("取消") } },
            confirmButton = {
                TextButton(enabled = !writing && preview != null, onClick = { save(false) }) { Text("保存") }
                TextButton(enabled = !writing && preview != null, onClick = { save(true) }) { Text("保存并分享") }
            },
        )
    }
}

private object AiShareImage {
    private const val WIDTH = 1080
    private const val MAX_HEIGHT = 6000
    private const val MARGIN = 72
    private const val INSET = 52
    private const val HEADER = 180
    private const val FOOTER = 100
    private const val TEXT_WIDTH = WIDTH - (MARGIN + INSET) * 2

    enum class Style(val label: String, val background: Int, val card: Int, val start: Int,
        val end: Int, val heading: Int, val body: Int) {
        CLASSIC("彩条卡片", 0xFF5C2D91.toInt(), Color.WHITE, 0xFF2857B8.toInt(), 0xFF13776C.toInt(), Color.WHITE, 0xFF1A1A1A.toInt()),
        COMIC("漫画日报", 0xFF0B0B0B.toInt(), 0xFF141414.toInt(), 0xFF8C1454.toInt(), 0xFFB21B65.toInt(), Color.WHITE, 0xFFF2F2F2.toInt()),
        NEON("霓虹科技", 0xFF0A0E27.toInt(), 0xFF121A3A.toInt(), 0xFF00E6FF.toInt(), 0xFFD67BFF.toInt(), 0xFF0A0E27.toInt(), 0xFFE8F4FF.toInt()),
        MINIMAL("极简白卡", 0xFFF2F2F7.toInt(), Color.WHITE, 0xFF007A36.toInt(), 0xFF007A36.toInt(), Color.WHITE, 0xFF1C1C1E.toInt()),
        REPORT("分析报告", 0xFFE3F2FD.toInt(), Color.WHITE, 0xFFE3F2FD.toInt(), 0xFFFDEBF4.toInt(), 0xFF1F3864.toInt(), 0xFF333333.toInt()),
    }

    suspend fun save(context: Context, title: String, subtitle: String, text: String, style: Style, authorized: () -> Boolean): Uri {
        check(authorized())
        val bitmap = render(title, subtitle, text, style)
        try {
            check(authorized())
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "WCX-AI-${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/WCX")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            var published = false
            try {
                checkNotNull(resolver.openOutputStream(uri)).use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                currentCoroutineContext().ensureActive()
                check(authorized())
                val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                check(resolver.update(uri, ready, null, null) == 1)
                published = true
                return uri
            } finally {
                if (!published) resolver.delete(uri, null, null)
            }
        } finally {
            bitmap.recycle()
        }
    }

    fun render(title: String, subtitle: String, text: String, style: Style, preview: Boolean = false): Bitmap {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
        paint.color = style.body
        paint.textSize = 38f
        val contentTop = MARGIN + HEADER + INSET
        val maxBody = MAX_HEIGHT - contentTop - MARGIN - FOOTER
        val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, TEXT_WIDTH)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(15f, 1f)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setMaxLines(maxBody / 64)
            .build()
        val height = (contentTop + layout.height + MARGIN + FOOTER).coerceIn(980, MAX_HEIGHT)
        // Reuse the exact same layout, but do not allocate a full-resolution bitmap on each style tap.
        val divisor = if (preview) 2 else 1
        val bitmap = Bitmap.createBitmap(WIDTH / divisor, (height + divisor - 1) / divisor, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if (preview) canvas.scale(.5f, .5f)
        canvas.drawColor(style.background)
        val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.card }
        canvas.drawRoundRect(MARGIN.toFloat(), MARGIN.toFloat(), (WIDTH - MARGIN).toFloat(),
            (height - MARGIN).toFloat(), 30f, 30f, framePaint)
        framePaint.shader = LinearGradient(MARGIN.toFloat(), 0f, (WIDTH - MARGIN).toFloat(), 0f,
            style.start, style.end, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(MARGIN.toFloat(), MARGIN.toFloat(), (WIDTH - MARGIN).toFloat(),
            (MARGIN + HEADER).toFloat(), 30f, 30f, framePaint)
        canvas.save()
        val left = (MARGIN + INSET).toFloat()
        canvas.clipRect(left, contentTop.toFloat(), left + TEXT_WIDTH, (height - MARGIN - FOOTER).toFloat())
        canvas.translate(left, contentTop.toFloat())
        layout.draw(canvas)
        canvas.restore()
        val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.heading; textSize = 50f; typeface = Typeface.DEFAULT_BOLD
        }
        canvas.drawText(TextUtils.ellipsize(title, label, TEXT_WIDTH.toFloat(), TextUtils.TruncateAt.END).toString(),
            left, MARGIN + if (subtitle.isBlank()) 106f else 83f, label)
        if (subtitle.isNotBlank()) {
            label.textSize = 30f
            label.typeface = Typeface.DEFAULT
            canvas.drawText(TextUtils.ellipsize(subtitle, label, TEXT_WIDTH.toFloat(), TextUtils.TruncateAt.END).toString(),
                left, MARGIN + 137f, label)
        }
        label.color = style.body
        label.textSize = 27f
        label.typeface = Typeface.DEFAULT
        val truncated = layout.height > maxBody || layout.getEllipsisCount(layout.lineCount - 1) > 0
        val footer = if (truncated) "由 WCX AI 生成 · 末尾内容已省略" else "由 WCX AI 生成"
        canvas.drawText(footer, left, height - MARGIN - 42f, label)
        return bitmap
    }
}
