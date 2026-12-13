package com.Johnny.wcx.features.items.beautify

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** 旧版会把主题气泡写入独立气泡目录。仅脱离可逐侧确认的旧副本，不删除原包、原图或备份。 */
internal object LegacyThemeBubbles {
    private const val MAX_BYTES = 2L * 1024 * 1024

    fun detach(
        root: File, id: String, packId: String,
        packBubbles: (String) -> Pair<File?, File?>?,
        validBackup: (File) -> Boolean
    ) {
        if (id.isBlank() || id == "." || id == ".." || '/' in id || '\\' in id) return
        val base = root.canonicalFile
        val store = File(base, "theme_store")
        // 已在主题测试版建立独立配置，或目录状态不明确时，不再推断旧版所有权。
        if (!Files.notExists(File(store, "profiles/$id").toPath(), NOFOLLOW_LINKS)) return
        val builtin = id in BuiltinThemes.retiredIds
        val owner: File
        val left = ThemePaths.LEFT_BUBBLE_FILE
        val right = ThemePaths.RIGHT_BUBBLE_FILE
        val sources = if (builtin) {
            if (packId.isNotEmpty()) return
            owner = File(store, "builtin/$id")
            File(owner, left) to File(owner, right)
        } else {
            if (packId != id) return
            owner = File(base, "themes/$id")
            packBubbles(id) ?: return
        }
        if (owner.canonicalFile != owner) return
        for ((side, source) in listOf(left to sources.first, right to sources.second)) {
            if (source == null || !source.canonicalFile.toPath().startsWith(owner.toPath())) continue
            val active = File(base, "assets/$side")
            val backup = File(store, "backup_bubbles/$side")
            val archive = File(store, "legacy_bubbles/$side")
            if (listOf(active, backup, archive).any { it.canonicalFile != it }) continue
            if (!Files.notExists(archive.toPath(), NOFOLLOW_LINKS) || !sameBytes(active, source)) continue
            if (Files.notExists(backup.toPath(), NOFOLLOW_LINKS)) {
                // 没有旧备份：保留可找回的副本，而非删除或改动独立功能开关。
                archive.parentFile!!.mkdirs()
                Files.move(active.toPath(), archive.toPath())
                continue
            }
            if (!smallFile(backup) || sameBytes(active, backup) || !validBackup(backup)) continue
            val staged = File.createTempFile("restore-", ".tmp", active.parentFile)
            try {
                backup.copyTo(staged, overwrite = true)
                if (!sameBytes(staged, backup)) continue
                archive.parentFile!!.mkdirs()
                Files.copy(active.toPath(), archive.toPath())
                if (!sameBytes(archive, source) || !sameBytes(active, archive)) continue
                Files.move(staged.toPath(), active.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                staged.delete()
            }
        }
    }

    private fun smallFile(file: File) =
        Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) && file.length() in 1..MAX_BYTES

    private fun sameBytes(first: File, second: File) =
        smallFile(first) && smallFile(second) && first.length() == second.length() &&
            first.readBytes().contentEquals(second.readBytes())
}
