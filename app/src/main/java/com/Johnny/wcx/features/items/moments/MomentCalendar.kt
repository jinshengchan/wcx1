package com.Johnny.wcx.features.items.moments

import android.app.Activity
import android.app.Application
import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.Johnny.wcx.features.api.core.WeApi
import com.Johnny.wcx.ui.content.AlertDialogContent
import com.Johnny.wcx.ui.utils.showComposeDialog
import com.Johnny.wcx.utils.HostInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class DayPost(val author: String, val time: Long, val text: String, val urls: List<String>)

internal fun timelineMediaUrl(raw: String): String? {
    val url = raw.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.port != (if (url.isHttps) 443 else 80)) return null
    if (!url.host.endsWith(".qpic.cn") && !url.host.endsWith(".weixin.qq.com") && !url.host.endsWith(".video.qq.com")) return null
    return url.newBuilder().scheme("https").port(443).build().toString()
}

internal object MomentCalendar : Application.ActivityLifecycleCallbacks {
    private var entry: TextView? = null

    override fun onActivityResumed(activity: Activity) {
        when (activity.javaClass.name) {
            "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI",
            "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI" -> Unit
            else -> return
        }
        detach()
        val root = activity.window.decorView as? FrameLayout ?: return
        val dp = activity.resources.displayMetrics.density
        val size = (48 * dp).toInt()
        val button = TextView(activity).apply {
            text = "日历"
            gravity = Gravity.CENTER
            setTextColor(android.graphics.Color.WHITE)
            setShadowLayer(4f * dp, 0f, 0f, android.graphics.Color.BLACK)
            setOnClickListener { pickDate(activity, LocalDate.now()) }
        }
        val params = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END)
        params.marginEnd = size
        params.topMargin = root.rootWindowInsets?.systemWindowInsetTop ?: 0
        button.setOnApplyWindowInsetsListener { v, insets ->
            if (params.topMargin != insets.systemWindowInsetTop) {
                params.topMargin = insets.systemWindowInsetTop
                v.requestLayout()
            }
            insets
        }
        root.addView(button, params)
        entry = button
        button.requestApplyInsets()
    }

    fun detach() {
        val old = entry ?: return
        entry = null
        old.post { (old.parent as? ViewGroup)?.removeView(old) }
    }

    override fun onActivityPaused(activity: Activity) { if (entry?.context === activity) detach() }
    override fun onActivityDestroyed(activity: Activity) = onActivityPaused(activity)
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

    private fun pickDate(activity: Activity, day: LocalDate) {
        DatePickerDialog(activity, { _, y, m, d ->
            showDay(activity, LocalDate.of(y, m + 1, d))
        }, day.year, day.monthValue - 1, day.dayOfMonth).apply {
            datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }

    private fun showDay(activity: Activity, day: LocalDate) {
        val account = WeApi.selfWxId.orEmpty()
        val zone = ZoneId.systemDefault()
        val time = DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
        showComposeDialog(activity) {
            var posts by remember { mutableStateOf<List<DayPost>>(emptyList()) }
            var status by remember { mutableStateOf("正在读取本机记录…") }
            LaunchedEffect(Unit) {
                val loaded = runCatching {
                    withContext(Dispatchers.IO) {
                        BatchDeleteMoments.loadTimelineDay(account, day.atStartOfDay(zone).toEpochSecond(),
                            day.plusDays(1).atStartOfDay(zone).toEpochSecond())
                    }
                }.getOrNull()
                if (loaded == null || account != WeApi.selfWxId) status = "无法读取当前账号的朋友圈数据库"
                else {
                    posts = loaded
                    status = if (loaded.isEmpty()) "当天暂无本机缓存记录" else ""
                }
            }
            AlertDialogContent(
                title = { Text("$day · 朋友圈") },
                text = {
                    if (status.isNotEmpty()) Text(status)
                    else LazyColumn(Modifier.heightIn(max = 460.dp)) {
                        items(posts) { post ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                                Text(post.author + "  " + time.format(Instant.ofEpochSecond(post.time)),
                                    color = MaterialTheme.colorScheme.primary)
                                if (post.text.isNotBlank()) Text(post.text)
                                post.urls.forEachIndexed { i, url -> Media(account, url, i + 1) }
                            }
                        }
                    }
                },
                dismissButton = { TextButton(onClick = { onDismiss(); pickDate(activity, day) }) { Text("换日期") } },
                confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
            )
        }
    }

    @Composable
    private fun Media(account: String, url: String, index: Int) {
        val video = url.contains("snsvideodownload", ignoreCase = true)
        var load by remember(url) { mutableStateOf(EnhanceQuery.cacheMedia) }
        var file by remember(url) { mutableStateOf<File?>(null) }
        var image by remember(url) { mutableStateOf<android.graphics.Bitmap?>(null) }
        var failed by remember(url) { mutableStateOf(false) }
        var play by remember(url) { mutableStateOf(false) }
        if (!load) {
            TextButton(onClick = { load = true }) { Text(if (video) "加载视频" else "加载图片 $index") }
            return
        }
        LaunchedEffect(url) {
            runCatching {
                val (local, bitmap) = withContext(Dispatchers.IO) {
                    val local = slots.withPermit { fetch(account, url, video) }
                    local to if (video) null else decode(local)
                }
                check(account == WeApi.selfWxId)
                file = local
                image = bitmap
            }.onFailure { failed = true }
        }
        when {
            failed -> Text("媒体不可用或文件过大")
            file == null -> Text("加载中…")
            !video -> image?.let { Image(it.asImageBitmap(), "图片 $index", Modifier.fillMaxWidth().heightIn(max = 320.dp)) }
            !play -> TextButton(onClick = { play = true }) { Text("播放视频") }
            else -> AndroidView(
                modifier = Modifier.fillMaxWidth().height(230.dp),
                factory = { context -> VideoView(context).apply {
                    setMediaController(MediaController(context))
                    setOnErrorListener { _, _, _ -> failed = true; true }
                    setVideoPath(file?.absolutePath)
                    start()
                } },
                onRelease = { it.stopPlayback() },
                onReset = null,
            )
        }
    }

    private val slots = Semaphore(2)
    private val client by lazy { OkHttpClient.Builder().followRedirects(false).build() }

    private fun decode(file: File): android.graphics.Bitmap {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeFile(file.path, opts)
        while (maxOf(opts.outWidth, opts.outHeight) / opts.inSampleSize > 1280) opts.inSampleSize *= 2
        opts.inJustDecodeBounds = false
        return checkNotNull(BitmapFactory.decodeFile(file.path, opts))
    }

    private suspend fun fetch(account: String, url: String, video: Boolean): File {
        check(account == WeApi.selfWxId && EnhanceQuery.isActive)
        val dir = File(HostInfo.application.cacheDir, "wcx-moments").apply { mkdirs() }
        val key = MessageDigest.getInstance("SHA-256").digest("$account\n$url".toByteArray()).toHexString()
        val target = File(dir, key)
        if (target.isFile) return target
        val temp = File.createTempFile("media", ".part", dir)
        try {
            val request = Request.Builder().url(url).header("Referer", "https://wx.qq.com/").build()
            client.newCall(request).execute().use { response ->
                check(response.code == 200)
                val type = response.body.contentType()?.type
                check(type == "application" || type == if (video) "video" else "image")
                val limit = (if (video) 32 else 8) * 1024 * 1024L
                val input = response.body.byteStream()
                val buffer = ByteArray(16384)
                var size = 0L
                temp.outputStream().use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        size += count
                        check(size <= limit)
                        output.write(buffer, 0, count)
                    }
                }
                check(size > 0 && account == WeApi.selfWxId && EnhanceQuery.isActive)
            }
            synchronized(slots) {
                var size = temp.length()
                dir.listFiles()?.filter { it.isFile && it.name != key && !it.name.endsWith(".part") }
                    ?.sortedByDescending { it.lastModified() }?.forEach {
                        size += it.length()
                        if (size > 128L * 1024 * 1024) it.delete()
                    }
                check(temp.renameTo(target))
            }
            return target
        } finally {
            temp.delete()
        }
    }
}
