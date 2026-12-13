package com.Johnny.wcx.utils

import java.io.RandomAccessFile
import java.nio.file.Path

/**
 * A single bounded slice, not an export. Run logs are newest first; reports start at the top.
 * The writer rotates run files at 4 MiB, so a normal run log still folds across the entire file
 * when explicitly opened. Native reports have no such size guarantee and are paged in both directions.
 */
internal data class LogWindow(
    val text: String,
    val page: Long,
    val pages: Long,
    val partialPreview: Boolean,
)

private const val LOG_REPORT_PREVIEW_BYTES = 30 * 1024
private const val LOG_RUN_PREVIEW_BYTES = 128 * 1024

internal fun readLogWindow(path: Path, run: Boolean, full: Boolean, requestedPage: Long = 0): LogWindow =
    RandomAccessFile(path.toFile(), "r").use { file ->
        val size = file.length()
        val pageBytes = when {
            !full && run -> LOG_RUN_PREVIEW_BYTES
            !full -> LOG_REPORT_PREVIEW_BYTES
            run -> 4 * 1024 * 1024
            else -> 128 * 1024
        }
        val pages = if (size == 0L) 1L else (size - 1) / pageBytes + 1L
        val page = if (full) requestedPage.coerceIn(0L, pages - 1L) else 0L
        val offset = page * pageBytes
        // Full-file page boundaries are fixed relative to byte zero (append-safe). For running
        // logs the last block is shown first; in preview, always use the most recent 128 KiB.
        val start = when {
            !run -> offset
            !full -> (size - pageBytes).coerceAtLeast(0L)
            else -> (pages - 1L - page) * pageBytes
        }
        val end = start + minOf(size - start, pageBytes.toLong())
        val from = file.textBoundary(start, size)
        val until = file.textBoundary(end, size)
        val bytes = ByteArray((until - from).toInt())
        file.seek(from)
        file.readFully(bytes)
        LogWindow(String(bytes, Charsets.UTF_8), page, pages, !full && (from != 0L || until != size))
    }

/**
 * Prefer a nearby line ending. An oversized single line is split at a UTF-8 code point instead.
 * A deterministic cut at each boundary avoids duplicated or discarded characters between pages.
 */
private fun RandomAccessFile.textBoundary(offset: Long, size: Long): Long {
    if (offset == 0L || offset == size) return offset
    val count = minOf(1024L, offset).toInt()
    val lookBehind = ByteArray(count)
    seek(offset - count)
    readFully(lookBehind)
    val lineEnd = lookBehind.indexOfLast { it == '\n'.code.toByte() }
    if (lineEnd >= 0) return offset - count + lineEnd + 1
    // If this cut lands in a code point, move its entire sequence onto the next page.
    // Moving backwards, rather than forwards, avoids an empty last page for trailing emoji.
    if ((read() and 0xC0) != 0x80) return offset
    var index = count - 1
    while (index > 0 && index > count - 3 && (lookBehind[index].toInt() and 0xC0) == 0x80) index--
    return offset - count + index
}

/** Only the header is needed to classify a file. Do not let a multi-MB first line defeat the cap. */
internal fun readLogHeader(path: Path): String = RandomAccessFile(path.toFile(), "r").use { file ->
    val bytes = ByteArray(minOf(2048L, file.length()).toInt())
    file.readFully(bytes)
    String(bytes, Charsets.UTF_8)
}

/** ACTION_SEND text runs through Binder. Never truncate the file or send a huge inline payload. */
internal fun readInlineLogOrNull(path: Path): String? = RandomAccessFile(path.toFile(), "r").use { file ->
    val size = file.length()
    if (size > 64 * 1024) return null
    val bytes = ByteArray(size.toInt())
    file.readFully(bytes)
    String(bytes, Charsets.UTF_8)
}

/** Index very long, expanded cards without constructing one giant Compose paragraph. */
internal fun logChunkOffsets(text: String, maxChars: Int = 2048): List<Int> {
    require(maxChars >= 2)
    val cuts = mutableListOf(0)
    var start = 0
    while (text.length - start > maxChars) {
        var end = start + maxChars
        val lineEnd = text.substring(start + maxChars / 2, end).lastIndexOf('\n')
        if (lineEnd >= 0) end = start + maxChars / 2 + lineEnd + 1
        if (text[end].isLowSurrogate() && text[end - 1].isHighSurrogate()) end--
        cuts.add(end)
        start = end
    }
    cuts.add(text.length)
    return cuts
}
