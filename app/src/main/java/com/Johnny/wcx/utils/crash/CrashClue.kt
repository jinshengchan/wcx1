package com.Johnny.wcx.utils.crash

/**
 * A local diagnostic clue, never a verdict. Names/messages from a third-party stack are not
 * copied into the summary. Preserve the existing report codes so older readers still work.
 */
internal enum class CrashClue(val title: String, val advice: String) {
    SYSTEM_RESTART("系统服务已断开", "检查是否伴随系统重启或系统服务异常。"),
    MODULE_STACK("含本模块或脚本调用", "对照出错前的操作，逐项排查最近启用的功能。"),
    OTHER_MODULE("含其他模块的调用线索", "可暂时关闭其他模块对比。仅凭调用栈不能确认责任。"),
    MIXED_MODULES("含多个模块的调用线索", "建议一次只开启一个模块复测。仅凭调用栈不能确认责任。"),
    RESOURCE_LOAD("资源加载失败", "检查微信版本和主题资源，恢复默认主题后复测。"),
    HOST_MEMORY_GUARD("微信进程守护触发", "请对照上次退出原因和内存占用，调用栈无法单独确定资源消耗来源。"),
    HOST_ASSERT("微信调用栈出现状态或参数异常", "记录触发操作，在未启用模块的环境中对比。"),
    HOST_STACK("含微信宿主调用", "记录微信版本和触发操作，调用栈不代表根因。"),
    UNKNOWN("线索不足", "请对照完整日志中的异常堆栈。");

    companion object {
        private val own = listOf("com.Johnny.wcx.", "h.Hchat.", "me.hd.wauxv.", "org.luckypray.dexkit.", "bsh.")
        private val platform = listOf(
            "de.robv.android.xposed.", "org.lsposed.", "io.github.libxposed.", "android.", "androidx.",
            "com.android.", "com.tencent.", "java.", "javax.", "kotlin.", "kotlinx.",
        )

        fun from(throwable: Throwable): CrashClue = runCatching {
            var ours = false
            var other = false
            var host = false
            var resource = false
            var assertion = false
            var memoryGuard = false
            // Cap the cause chain, including custom or cyclic Throwable implementations.
            for (cause in generateSequence(throwable) { it.cause }.take(16)) {
                when (cause.javaClass.name) {
                    "android.os.DeadSystemException", "android.os.DeadSystemRuntimeException" -> return SYSTEM_RESTART
                    "android.content.res.Resources\$NotFoundException" -> resource = true
                    "java.lang.IllegalStateException", "java.lang.IllegalArgumentException",
                    "java.lang.UnsupportedOperationException" -> assertion = true
                }
                val message = cause.message.orEmpty()
                if (message.contains("ProcessEfl found exception", true) ||
                    message.contains("ProcessElf found exception", true)) memoryGuard = true
                for (frame in cause.stackTrace) {
                    if (frame.className.startsWith("com.tencent.mm.") &&
                        frame.className.endsWith(".AbstractProcessChecker")) memoryGuard = true
                    val name = frame.className
                    when {
                        own.any(name::startsWith) -> ours = true
                        name.startsWith("com.tencent.mm.") -> host = true
                        platform.none(name::startsWith) &&
                            (".xposed." in name || ".xposed_" in name || "XposedHook" in name ||
                                name.contains(".hook.", ignoreCase = true)) -> other = true
                    }
                }
            }
            when {
                ours && other -> MIXED_MODULES
                ours -> MODULE_STACK
                other -> OTHER_MODULE
                resource -> RESOURCE_LOAD
                memoryGuard -> HOST_MEMORY_GUARD
                host && assertion -> HOST_ASSERT
                host -> HOST_STACK
                else -> UNKNOWN
            }
        }.getOrDefault(UNKNOWN)

        fun read(report: String): CrashClue? {
            val field = report.lineSequence().take(14).firstOrNull {
                it.startsWith("Crash Classification: ") || it.startsWith("Category: ")
            } ?: return null
            return when (val code = field.substringAfter(": ").substringBefore(' ').trim()) {
                "MODULE" -> MODULE_STACK
                "HOST_RESOURCE" -> RESOURCE_LOAD
                "HOST_OTHER" -> UNKNOWN
                else -> entries.firstOrNull { it.name == code }
            }
        }
    }
}
