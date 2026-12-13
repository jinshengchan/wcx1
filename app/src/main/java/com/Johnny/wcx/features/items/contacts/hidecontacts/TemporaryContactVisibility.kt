package com.Johnny.wcx.features.items.contacts.hidecontacts

import java.util.Collections
import java.util.IdentityHashMap

/** Tracks visible owners on the main thread without mistaking rotation for a background exit. */
internal class TemporaryContactVisibility<T : Any> {
    private val visible = Collections.newSetFromMap(IdentityHashMap<T, Boolean>())

    fun start(owner: T) {
        visible.add(owner)
    }

    fun stop(owner: T, changingConfigurations: Boolean): Boolean {
        visible.remove(owner)
        return visible.isEmpty() && !changingConfigurations
    }

    fun forget(owner: T) {
        visible.remove(owner)
    }

    fun isBackground(): Boolean = visible.isEmpty()

    fun reset() {
        visible.clear()
    }
}
