package com.traid.support.ollama

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** ADR-0021 12절. P0이 가장 높다. 어느 일이 어느 등급인지는 호출자가 정한다. */
enum class LlmPriority { P0, P1, P2, P3, P4, P5, P6 }

data class LlmBacklog(
    val running: Boolean,
    val waiting: Map<LlmPriority, Int>,
    val oldestWait: Map<LlmPriority, Duration>,
) {
    fun oldestWaitAtOrAbove(highest: LlmPriority): Duration =
        oldestWait.filterKeys { it.ordinal <= highest.ordinal }.values.maxOrNull() ?: Duration.ZERO

    val totalWaiting: Int get() = waiting.values.sum()
}

/** ADR-0021 12절: 로컬 LLM 호출은 한 번에 하나, 등급 순서로 들어간다. */
class LocalLlmGate(
    private val clock: Clock = Clock.systemUTC(),
) {
    private class Ticket(
        val priority: LlmPriority,
        val seq: Long,
        val since: Instant,
    )

    private val lock = ReentrantLock()
    private val turn = lock.newCondition()
    private val queue = PriorityQueue(compareBy<Ticket>({ it.priority.ordinal }, { it.seq }))
    private val seq = AtomicLong()
    private var busy = false

    fun <T> call(
        priority: LlmPriority,
        block: () -> T,
    ): T {
        val ticket = Ticket(priority, seq.incrementAndGet(), clock.instant())
        lock.withLock {
            queue.add(ticket)
            try {
                while (busy || queue.peek() !== ticket) turn.await()
            } catch (e: InterruptedException) {
                queue.remove(ticket)
                turn.signalAll()
                throw e
            }
            queue.poll()
            busy = true
        }
        try {
            return block()
        } finally {
            lock.withLock {
                busy = false
                turn.signalAll()
            }
        }
    }

    fun backlog(): LlmBacklog =
        lock.withLock {
            val now = clock.instant()
            val byPriority = queue.groupBy { it.priority }
            LlmBacklog(
                running = busy,
                waiting = byPriority.mapValues { it.value.size },
                oldestWait =
                    byPriority.mapValues { (_, list) ->
                        Duration.between(list.minOf { it.since }, now).coerceAtLeast(Duration.ZERO)
                    },
            )
        }

    companion object {
        /** ADR-0021 12절: P0~P3이 30분 넘게 기다리면 판정·정세 실행을 미룬다. */
        val SKIP_AFTER: Duration = Duration.ofMinutes(30)

        fun tradingWorkIsBacklogged(backlog: LlmBacklog): Boolean = backlog.oldestWaitAtOrAbove(LlmPriority.P3) > SKIP_AFTER
    }
}
