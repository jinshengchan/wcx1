package com.Johnny.wcx.features.api.core

/** Allows one cold-start lookup at a time, with a bounded retry rate per current account. */
internal class MessageDbReadProbe(private val cooldownMs: Long) {
    private var inFlight = false
    private var lastAccount: String? = null
    private var lastAttempt = 0L

    @Synchronized
    fun begin(account: String, now: Long): Boolean {
        if (account.isBlank() || inFlight) return false
        if (lastAccount == account && now - lastAttempt < cooldownMs) return false
        lastAccount = account
        lastAttempt = now
        inFlight = true
        return true
    }

    @Synchronized
    fun end() {
        inFlight = false
    }
}
