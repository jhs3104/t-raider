package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.trading.command.domain.service.Rejection
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.RuleSet
import org.slf4j.LoggerFactory
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** 한 종목을 훑은 결과: 신호이거나 사유가 있는 탈락이다. */
sealed interface Scanned<out H> {
    data class Hit<H>(
        val hit: H,
    ) : Scanned<H>

    data class Rejected(
        val reason: String,
    ) : Scanned<Nothing>
}

/**
 * 가격 신호를 하루 한 번(시장마다, 그 시장의 장이 끝난 뒤) 훑는 공통 틀 (ADR-0020). 순환마다 구성 종목 전체의 일봉을 받지 않는다.
 * 돌파 경로([BreakoutScanner])와 백테스트 전용 반등 경로([ReboundScanner])가 같은 틀을 쓰고, 종목 하나의 신호 판단([detect])만 다르다.
 * - 훑는 대상: 쓸 수 있는 시장의 현재 지수 구성 종목 가운데 비중이 큰 `breakout.scanMaxPerMarket`개.
 * - 신호를 보는 봉: 그 시장의 마지막 완결된 일봉([lastCompletedDate]). 진행 중인 봉은 일봉 공급자가 줘도 버린다.
 * - 한 순환에 받는 일봉은 [batchPerCycle]개이고 [wallBudget]을 넘으면 멈춘다. 나머지는 다음 순환이 이어서 한다.
 *   훑기는 순환의 맨 끝에서 부르므로 청산과 보호 주문은 훑기를 기다리지 않는다.
 * - 결과는 메모리에 둔다. 같은 날(같은 완결 일봉)에는 다시 훑지 않고, 다음 장에서 그 후보를 쓴다. 엔진이 다시 시작하면 새로 훑는다.
 * 토스 호출 제한은 시세 공급자가 따로 지킨다. 이 클래스는 그 위에 얹는 상한이다.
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

    /** 이 경로가 켜져 있는가. 꺼져 있으면 훑지 않는다. */
    protected abstract val enabled: Boolean

    /** 종목마다 받는 일봉 수. */
    protected abstract val lookbackBars: Int

    /** 로그에 쓰는 경로 이름. */
    protected abstract val label: String

    /** 완결된 일봉(마지막 봉이 신호를 보는 봉)으로 한 종목의 신호를 판단한다. */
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

        /** 일봉이 아직 안 나온(STALE_BAR) 종목 수와 다시 훑은 횟수, 다음에 다시 훑을 수 있는 시각. */
        var staleCount = 0
        var retries = 0
        var retryAfter: Instant? = null
        val finished: Boolean get() = finishedAt != null

        fun reject(reason: String) {
            rejections[reason] = (rejections[reason] ?: 0) + 1
        }
    }

    private val jobs = HashMap<Market, Job<H>>()

    /** 훑기가 끝난 시장의 신호. 신호를 낸 일봉이 지금 기준 마지막 완결된 일봉일 때만 쓴다(오래된 신호는 쓰지 않는다). */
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

    /**
     * 훑기를 한 걸음 진행한다. 새 완결 일봉이 생긴 시장은 새로 시작하고, 이미 끝난 시장은 건드리지 않는다.
     * 구성 종목을 쓸 수 없는 시장(없음, 낡음)은 훑지 않는다.
     */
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

    /**
     * 끝까지 훑었다. 모든 종목이 STALE_BAR(공급자가 그날 일봉을 아직 내지 않았다)였으면 그날 훑기를 끝난 것으로 치지 않고
     * [RETRY_INTERVAL] 뒤에 다시 훑는다(최대 [MAX_RETRIES]번). 그래도 안 나오면 그대로 끝낸다.
     */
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
                    // 일봉 공급자가 진행 중인 봉을 줘도 신호를 보는 봉은 마지막 완결된 일봉이다.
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

    /**
     * 그 시장에서 마지막으로 끝난 정규장의 날짜. 장이 이미 끝났으면 오늘이고, 아니면(장전, 장중, 휴장) 오늘 이전의 마지막 거래일이다.
     * 이 날짜의 일봉까지가 완결된 일봉이다.
     */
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
