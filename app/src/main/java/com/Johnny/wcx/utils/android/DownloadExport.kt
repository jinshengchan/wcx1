package com.Johnny.wcx.utils.android

import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import com.Johnny.wcx.utils.HostInfo
import java.io.OutputStream

internal fun writeDownloadExport(fileName: String, mimeType: String, write: (OutputStream) -> Unit) {
    val resolver = HostInfo.application.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/WCX")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    var published = false
    try {
        checkNotNull(resolver.openOutputStream(uri)).use(write)
        val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        check(resolver.update(uri, ready, null, null) == 1)
        published = true
    } finally {
        if (!published) runCatching { resolver.delete(uri, null, null) }
    }
}
