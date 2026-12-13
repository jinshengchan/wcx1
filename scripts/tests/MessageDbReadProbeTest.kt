package com.Johnny.wcx.features.api.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

fun main() {
    val probe = MessageDbReadProbe(3000)
    check(!probe.begin("", 0))
    check(probe.begin("alpha", 0))
    check(!probe.begin("alpha", 5000)) { "No reentrant lookup while the getter or its hook is running" }
    check(!probe.begin("beta", 10)) { "No parallel probe on account switch" }
    probe.end()
    check(!probe.begin("alpha", 2999))
    check(probe.begin("alpha", 3000))
    probe.end()
    check(probe.begin("beta", 3001)) { "A different account should not inherit the old cooldown" }
    probe.end()
    check(!probe.begin("beta", 3002))

    val concurrentProbe = MessageDbReadProbe(3000)
    val start = CountDownLatch(1)
    val tried = CountDownLatch(24)
    val done = CountDownLatch(24)
    val passes = AtomicInteger()
    repeat(24) {
        Thread {
            start.await()
            val allowed = concurrentProbe.begin("alpha", 100)
            if (allowed) passes.incrementAndGet()
            tried.countDown()
            if (allowed) {
                tried.await()
                concurrentProbe.end()
            }
            done.countDown()
        }.start()
    }
    start.countDown()
    done.await()
    check(passes.get() == 1)
    check(concurrentProbe.begin("alpha", 3100))
    concurrentProbe.end()
    println("PASS: eligible first read, re-entry, retry boundary, account switching and parallel reads")
}
