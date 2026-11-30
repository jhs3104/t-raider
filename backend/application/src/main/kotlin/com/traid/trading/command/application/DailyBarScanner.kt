package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleSet
import org.slf4j.LoggerFactory
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

sealed interface Scanned<out H> {
    data class Hit<H>(
        val hit: H,
    ) : Scanned<H>

    data class Rejected(
        val reason: String,
    ) : Scanned<Nothing>
}

/**
 * ADR-0020. 신호는 그 시장의 마지막 완결 일봉으로만 본다(진행 중인 봉은 공급자가 줘도 버린다).
 * 결과는 메모리에 둔다. 같은 날에는 다시 훑지 않고, 엔진이 다시 시작하면 새로 훑는다.
 * 토스 호출 제한은 시세 공급자가 지킨다. 이 클래스는 그 위에 얹는 상한이다.
 */
abstract class DailyBarScanner<H : Any>(
    protected val rules: RuleSet,
    private val quotes: QuoteSource,
    private val calendar: TradingCalendar,
    private val batchPerCycle: Int,
    private val wallBudget: Duration,
    private val nanoTime: () -> Long,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    protected abstract val enabled: Boolean

    protected abstract val lookbackBars: Int

    protected abstract val label: String

    protected abstract fun detect(
        member: IndexMember,
        market: Market,
        candles: List<DailyCandle>,
    ): Scanned<H>

    private class Job<T>(
        val key: LocalDate,
        val queue: List<IndexMember>,
    ) {
        var next = 0
        val hits = mutableListOf<T>()
        val rejections = linkedMapOf<String, Int>()
        var finishedAt: Instant? = null

        var staleCount = 0
        var retries = 0
        var retryAfter: Instant? = null
        val finished: Boolean get() = finishedAt != null

        fun reject(reason: String) {
            rejections[reason] = (rejections[reason] ?: 0) + 1
        }
    }

    private val jobs = HashMap<Market, Job<H>>()

    /** 오래된 신호는 쓰지 않는다. 신호를 낸 일봉이 지금 기준 마지막 완결 일봉일 때만 쓴다. */
    @Synchronized
    fun hits(now: Instant): List<H> =
        Market.entries.flatMap { m ->
            val job = jobs[m]
            if (job != null && job.finished && job.key == lastCompletedDate(m, now)) job.hits else emptyList()
        }

    @Synchronized
    fun status(): List<ScanStatus> =
        Market.entries.mapNotNull { m ->
            jobs[m]?.let {
                ScanStatus(m, it.key, it.finished, it.queue.size, it.next, it.hits.size, it.rejections.toMap(), it.finishedAt)
            }
        }

    @Synchronized
    fun advance(
        membership: IndexMembership,
        now: Instant,
    ) {
        if (!enabled) return
        var left = batchPerCycle
        val deadline = nanoTime() + wallBudget.toNanos()
        val live = membership.fresh(now, rules.selection.membershipMaxAge)
        for (market in Market.entries) {
            if (left <= 0 || nanoTime() >= deadline) return
            if (!membership.assess(market, now, rules.selection.membershipMaxAge).usable) continue
            val key = lastCompletedDate(market, now)
            var job = jobs[market]
            if (job == null || job.key != key) {
                job = Job(key, queueOf(live, market))
                jobs[market] = job
            }
            if (job.retryAfter?.isAfter(now) == true) continue
            while (!job.finished && left > 0 && nanoTime() < deadline) {
                if (job.next >= job.queue.size) break
                scanOne(job, market, job.queue[job.next++])
                left--
            }
            if (!job.finished && job.next >= job.queue.size) complete(job, now)
        }
    }

    /** 모든 종목이 STALE_BAR(공급자가 그날 일봉을 아직 내지 않음)였으면 [RETRY_INTERVAL] 뒤에 다시 훑는다(최대 [MAX_RETRIES]번). */
    private fun complete(
        job: Job<H>,
        now: Instant,
    ) {
        if (job.queue.isNotEmpty() && job.staleCount == job.queue.size && job.retries < MAX_RETRIES) {
            job.retries++
            job.retryAfter = now.plus(RETRY_INTERVAL)
            job.next = 0
            job.staleCount = 0
            job.hits.clear()
            job.rejections.clear()
            return
        }
        job.finishedAt = now
    }

    private fun queueOf(
        live: IndexMembership,
        market: Market,
    ): List<IndexMember> =
        live
            .members(market)
            .sortedWith(compareByDescending<IndexMember> { it.weight ?: Double.NEGATIVE_INFINITY }.thenBy { it.symbol.value })
            .take(rules.breakout.scanMaxPerMarket)

    private fun scanOne(
        job: Job<H>,
        market: Market,
        member: IndexMember,
    ) {
        val candles =
            try {
                quotes
                    .dailyCandles(member.symbol, market, job.key.plusDays(1), lookbackBars)
                    // 공급자가 진행 중인 봉을 줘도 신호는 마지막 완결 일봉으로 본다.
                    .filter { !it.date.isAfter(job.key) }
            } catch (e: Exception) {
                log.warn("{} scan {} failed: {}", label, member.symbol.value, e.javaClass.simpleName)
                job.reject(Rejection.SCAN_ERROR)
                return
            }
        if (candles.isNotEmpty() && candles.last().date != job.key) {
            job.reject(Rejection.STALE_BAR)
            job.staleCount++
            return
        }
        when (val r = detect(member, market, candles)) {
            is Scanned.Hit -> job.hits += r.hit
            is Scanned.Rejected -> job.reject(r.reason)
        }
    }

    fun lastCompletedDate(
        market: Market,
        now: Instant,
    ): LocalDate {
        val today = MarketSessions.tradingDateOf(market, now)
        val status = MarketSessions.status(market, now) { tradingDay(market, it) }
        if (status == SessionStatus.CLOSED) return today
        var d = today.minusDays(1)
        repeat(LOOKBACK_DAYS) {
            if (tradingDay(market, d)) return d
            d = d.minusDays(1)
        }
        return today.minusDays(1)
    }

    private fun tradingDay(
        market: Market,
        date: LocalDate,
    ): Boolean = runCatching { calendar.isTradingDay(market, date) }.getOrDefault(date.dayOfWeek !in WEEKEND)

    private companion object {
        const val LOOKBACK_DAYS = 10
        const val MAX_RETRIES = 3

        // 일봉 캐시(TossQuoteSource.closesTtl, 1시간)보다 길어야 다시 훑을 때 새 봉을 받는다.
        val RETRY_INTERVAL: Duration = Duration.ofMinutes(70)
        val WEEKEND = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    }
}
