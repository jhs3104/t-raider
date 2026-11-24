package com.traid.support.ollama

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 로컬 LLM 호출의 등급 (ADR-0021 12절). [P0]이 가장 높다. 문은 기술 코드라서 등급이 무슨 일인지 모른다.
 * 어느 일이 어느 등급인지는 각 호출자의 infra가 정한다(분위기 P0, 의견(보유) P1, 공시 판정 P2, 의견(나머지) P3,
 * 비교용 로컬 판정 P4, 테마 분류 P5, 국제 정세 P6).
 */
enum class LlmPriority { P0, P1, P2, P3, P4, P5, P6 }

/** 지금 기다리는 호출. [oldestWait]는 등급마다 가장 오래 기다린 시간이다. */
data class LlmBacklog(
    val running: Boolean,
    val waiting: Map<LlmPriority, Int>,
    val oldestWait: Map<LlmPriority, Duration>,
) {
    /** [highest] 이상(숫자가 작거나 같은) 등급 가운데 가장 오래 기다린 시간. 기다리는 호출이 없으면 0. */
    fun oldestWaitAtOrAbove(highest: LlmPriority): Duration =
        oldestWait.filterKeys { it.ordinal <= highest.ordinal }.values.maxOrNull() ?: Duration.ZERO

    val totalWaiting: Int get() = waiting.values.sum()
}

/**
 * 로컬 LLM 호출이 모두 지나는 문 (ADR-0021 12절). 한 번에 하나만 부르고(같은 모델 하나를 쓴다), 기다리는 호출은
 * 등급 순서(같은 등급이면 먼저 온 순서)로 들어간다. 건너뛸지는 정하지 않는다: 호출자의 infra가 [backlog]를 보고 정한다.
 */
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

    /** [priority] 등급으로 차례를 기다렸다가 [block]을 부른다. 기다리는 동안 끊기면(interrupt) 차례를 버리고 예외를 그대로 던진다. */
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
        /** 판정·정세 스케줄러가 건너뛰는 기준: 매매에 가까운 등급(P0~P3)이 이만큼 기다렸으면 그 실행을 미룬다. */
        val SKIP_AFTER: Duration = Duration.ofMinutes(30)

        /** 높은 등급(P0~P3)의 가장 오래 기다린 호출이 [SKIP_AFTER]를 넘었는가. */
        fun tradingWorkIsBacklogged(backlog: LlmBacklog): Boolean = backlog.oldestWaitAtOrAbove(LlmPriority.P3) > SKIP_AFTER
    }
}
