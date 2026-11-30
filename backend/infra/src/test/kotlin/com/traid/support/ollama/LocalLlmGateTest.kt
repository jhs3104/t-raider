package com.traid.support.ollama

import com.traid.testsupport.MutableClock
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalLlmGateTest {
    @Test
    fun waitingCallsEnterByPriorityThenArrivalOrder() {
        val gate = LocalLlmGate()
        val order = Collections.synchronizedList(mutableListOf<String>())
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        // 첫 호출이 문을 잡고 있는 동안 낮은 등급, 높은 등급, 같은 높은 등급 순으로 줄을 선다.
        val holder =
            thread {
                gate.call(LlmPriority.P5) {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    order += "holder"
                }
            }
        started.await(5, TimeUnit.SECONDS)
        val waiters = mutableListOf<Thread>()

        fun enqueue(
            name: String,
            p: LlmPriority,
        ) {
            val before = gate.backlog().totalWaiting
            waiters += thread { gate.call(p) { order += name } }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (gate.backlog().totalWaiting == before && System.nanoTime() < deadline) Thread.sleep(5)
        }
        enqueue("theme", LlmPriority.P5)
        enqueue("mood", LlmPriority.P0)
        enqueue("opinion-held", LlmPriority.P1)
        enqueue("mood-2", LlmPriority.P0)
        assertEquals(4, gate.backlog().totalWaiting)
        assertTrue(gate.backlog().running)

        release.countDown()
        holder.join(5000)
        waiters.forEach { it.join(5000) }
        assertEquals(listOf("holder", "mood", "mood-2", "opinion-held", "theme"), order)
        assertEquals(0, gate.backlog().totalWaiting)
        assertFalse(gate.backlog().running)
    }

    @Test
    fun onlyOneCallRunsAtATime() {
        val gate = LocalLlmGate()
        var inside = 0
        var maxInside = 0
        val threads =
            (0 until 8).map { i ->
                thread {
                    gate.call(LlmPriority.entries[i % LlmPriority.entries.size]) {
                        synchronized(this) {
                            inside++
                            maxInside = maxOf(maxInside, inside)
                        }
                        Thread.sleep(5)
                        synchronized(this) { inside-- }
                    }
                }
            }
        threads.forEach { it.join(5000) }
        assertEquals(1, maxInside)
    }

    @Test
    fun aFailingCallReleasesTheGate() {
        val gate = LocalLlmGate()
        runCatching { gate.call(LlmPriority.P0) { error("boom") } }
        assertEquals("ok", gate.call(LlmPriority.P6) { "ok" })
    }

    @Test
    fun backlogReportsTheOldestWaitOfTheTradingGrades() {
        val clock = MutableClock(Instant.parse("2026-11-24T00:00:00Z"))
        val gate = LocalLlmGate(clock)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder =
            thread {
                gate.call(LlmPriority.P6) {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                }
            }
        started.await(5, TimeUnit.SECONDS)
        val waiter = thread { gate.call(LlmPriority.P1) { } }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (gate.backlog().totalWaiting == 0 && System.nanoTime() < deadline) Thread.sleep(5)
        clock.now = clock.now.plus(Duration.ofMinutes(31))
        val backlog = gate.backlog()
        assertEquals(Duration.ofMinutes(31), backlog.oldestWaitAtOrAbove(LlmPriority.P3))
        assertTrue(LocalLlmGate.tradingWorkIsBacklogged(backlog))
        release.countDown()
        holder.join(5000)
        waiter.join(5000)
        assertFalse(LocalLlmGate.tradingWorkIsBacklogged(gate.backlog()))
    }
}
