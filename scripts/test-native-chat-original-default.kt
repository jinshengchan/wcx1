package com.Johnny.wcx.features.items.chat

/** Synthetic native picker session: same reducer state serves the grid and preview. */
fun main() {
    data class Arguments(val original: Boolean)
    class Session(var original: Boolean)
    val scope = NativeChatOriginalDefault()

    fun default(value: Arguments, enabled: Boolean = true): Boolean =
        value.original || (enabled && scope.appliesTo(value))

    fun newPicker(value: Arguments, enabled: Boolean = true): Session {
        scope.enter(value)
        return try { Session(default(value, enabled)) } finally { scope.leave() }
    }

    val chat = Arguments(false)
    val other = Arguments(false)
    check(chat == other && chat !== other)
    // Nothing is forced outside a chat provider's initial state creation.
    check(!default(chat))
    check(!newPicker(chat, enabled = false).original)
    check(default(Arguments(true)))
    scope.enter(chat)
    try {
        check(default(chat))
        check(!default(other))
        // Nested/unrecognized caller must not inherit the outer route.
        scope.enter(null)
        try {
            check(!default(chat))
            check(!scope.appliesTo(null))
        } finally {
            scope.leave()
        }
        check(default(chat))
        var anotherThread = true
        Thread { anotherThread = default(chat) }.apply { start(); join() }
        check(!anotherThread)
    } finally {
        scope.leave()
    }
    check(!default(chat))
    runCatching {
        scope.enter(chat)
        try { error("synthetic native initialization error") } finally { scope.leave() }
    }
    check(!scope.appliesTo(chat))

    // Chat + album -> select photo -> preview -> manual uncheck -> back -> preview again.
    val picker = newPicker(chat)
    fun preview(session: Session) = session
    check(picker.original && preview(picker).original)
    preview(picker).original = false
    check(!picker.original && !preview(picker).original)
    check(newPicker(chat).original)  // New independent picker gets the configured default again.
    check(!picker.original)
    check(!newPicker(other, enabled = false).original)
    println("PASS: chat original default, manual uncheck, nested scope, exceptions, and next session")
}
