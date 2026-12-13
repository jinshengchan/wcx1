package com.Johnny.wcx.features.items.contacts.hidecontacts

private data class Screen(val name: String)

fun main() {
    val tracker = TemporaryContactVisibility<Screen>()
    val home = Screen("home")
    val rotated = Screen("home")
    val chat = Screen("chat")
    tracker.start(home)
    tracker.start(home)
    check(!tracker.stop(home, changingConfigurations = true))
    tracker.start(rotated)
    check(!tracker.isBackground())
    tracker.start(chat)
    check(!tracker.stop(rotated, changingConfigurations = false))
    check(tracker.stop(chat, changingConfigurations = false))
    check(tracker.isBackground())
    tracker.start(home)
    check(!tracker.isBackground()) // Re-entered before deferred callback, so do not re-hide.
    tracker.start(rotated)
    check(!tracker.stop(home, changingConfigurations = false)) // Equivalent screen names are different instances.
    tracker.forget(rotated)
    check(tracker.isBackground())
    check(tracker.stop(chat, changingConfigurations = false)) // Registered after this screen was started.
    tracker.start(home)
    tracker.reset()
    check(tracker.isBackground())
    println("PASS: rotation, inter-screen handoff, delayed re-entry, identity, late registration and teardown")
}
