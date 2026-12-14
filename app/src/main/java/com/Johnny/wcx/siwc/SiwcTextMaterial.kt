package com.Johnny.wcx.siwc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Transient activity-owned input. No restored instance state, clipboard reads, or host lookup. */
internal class SiwcTextMaterial {
    var input by mutableStateOf("")
        private set
    var tooLong by mutableStateOf(false)
        private set
    var preview by mutableStateOf<String?>(null)
        private set
    var approved by mutableStateOf(false)
        private set
    val canPreview get() = !tooLong && SiwcProtocol.validMaterial(input)

    fun edit(value: String) {
        if (preview != null) return
        // Keep the previous edit, not a silently shortened prefix of new material.
        tooLong = value.length > SiwcProtocol.MAX_MESSAGE
        if (!tooLong) input = value
    }

    fun showPreview() {
        if (!canPreview || preview != null) return
        preview = input
        approved = false
    }

    fun approve(value: Boolean) {
        approved = value && preview != null
    }

    fun consumeApproval(): String? {
        if (!approved) return null
        approved = false
        return preview?.takeIf(SiwcProtocol::validMaterial)
    }

    fun revoke() {
        approved = false
    }

    fun returnToEdit() {
        approved = false
        preview = null
    }

    fun clear() {
        returnToEdit()
        input = ""
        tooLong = false
    }
}
