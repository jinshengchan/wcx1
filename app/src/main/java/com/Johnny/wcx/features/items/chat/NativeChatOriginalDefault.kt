package com.Johnny.wcx.features.items.chat

/** Limit the initial preference to the native chat provider's synchronous state creation. */
internal class NativeChatOriginalDefault {
    private val arguments = ThreadLocal<MutableList<Any?>>()

    fun enter(value: Any?) {
        val stack = arguments.get() ?: ArrayList<Any?>(1).also { arguments.set(it) }
        stack.add(value)
    }

    fun leave() {
        val stack = arguments.get() ?: return
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        if (stack.isEmpty()) arguments.remove()
    }

    fun appliesTo(value: Any?): Boolean = value != null && arguments.get()?.lastOrNull() === value
}
