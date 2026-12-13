package com.Johnny.wcx.features.items.debug

import android.app.AlertDialog
import android.app.Application
import android.os.Debug
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.Johnny.wcx.features.core.ClickableFeature
import com.Johnny.wcx.features.core.Feature
import com.Johnny.wcx.utils.WeLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Feature(name = "内存分析", categories = ["调试"], description = "分析微信内存占用组成")
object ProfileMemory : ClickableFeature() {

    private const val TAG = "ProfileMemory"

    override val noSwitchWidget = true

    override fun onClick(context: ComponentActivity) {
        if (context.isFinishing || context.isDestroyed) return
        val dialog = AlertDialog.Builder(context)
            .setTitle("内存分析")
            .setMessage("正在分析当前进程的内存占用…")
            .setPositiveButton("关闭", null)
            .show()
        val analysis = context.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { collectMemorySnapshot() }
                    .onSuccess { snapshot -> runCatching { WeLogger.d(TAG, "\n" + snapshot) } }
                    .onFailure { error -> runCatching { WeLogger.e(TAG, "Memory analysis failed", error) } }
            }
            if (dialog.isShowing && !context.isFinishing && !context.isDestroyed) {
                dialog.setMessage(
                    result.getOrNull() ?: "未能读取当前进程的内存数据，请稍后重试。",
                )
            }
        }
        dialog.setOnDismissListener { analysis.cancel() }
    }

    private fun collectMemorySnapshot(): String {
        val pid = Process.myPid()

        // 1. Debug.MemoryInfo — detailed PSS/RSS breakdown
        val mi = Debug.MemoryInfo()
        Debug.getMemoryInfo(mi)

        // 2. Runtime heap stats
        val rt = Runtime.getRuntime()
        val heapUsedKb = (rt.totalMemory() - rt.freeMemory()) / 1024
        val heapMaxKb = rt.maxMemory() / 1024

        // 3. /proc/self/status — native RSS
        val procStatus = readProcStatus()

        fun procMemory(key: String): String = procStatus[key]?.let { "$it kB" } ?: "未取得"
        return buildString {
            appendLine("当前进程：${Application.getProcessName()} (PID $pid)")
            appendLine()
            appendLine("总内存占用（PSS）：${mi.totalPss} kB")
            appendLine("Java / 原生 / 其他 PSS：${mi.dalvikPss} / ${mi.nativePss} / ${mi.otherPss} kB")
            appendLine("Java 堆已用 / 上限：$heapUsedKb / $heapMaxKb kB")
            appendLine("常驻内存（RSS）：${procMemory("VmRSS")}")
            appendLine("虚拟内存峰值：${procMemory("VmPeak")}")
            appendLine("交换空间：${procMemory("VmSwap")}")
            appendLine("私有脏页 / 干净页：${mi.totalPrivateDirty} / ${mi.totalPrivateClean} kB")
            appendLine("共享脏页：${mi.totalSharedDirty} kB")
            append("线程数：${procStatus["Threads"] ?: "未取得"}")
        }
    }

    // ── /proc/self/status parser ──────────────────────────────────────────────

    private fun readProcStatus(): Map<String, String> = buildMap {
        runCatching {
            java.io.File("/proc/self/status").forEachLine { line ->
                val parts = line.split(":\\s+".toRegex(), limit = 2)
                if (parts.size == 2) put(parts[0].trim(), parts[1].trim().removeSuffix(" kB"))
            }
        }.onFailure { WeLogger.e(TAG, "/proc read failed", it) }
    }
}
