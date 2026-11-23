package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.CandidateSelector
import com.traid.trading.command.domain.IndexMembership
import com.traid.trading.command.domain.IndexMembershipSource
import com.traid.trading.command.domain.IndicatorReading
import com.traid.trading.command.domain.JudgmentDirection
import com.traid.trading.command.domain.JudgmentInput
import com.traid.trading.command.domain.RuleSet
import com.traid.trading.command.domain.SymbolForm
import com.traid.trading.command.domain.TradingLimits
import com.traid.trading.command.domain.TradingScope
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** 저장된 판정과 지표 이력(시점 기준 계약 뷰). 운영 시작 뒤 것만 있다. */
interface StoredJudgmentHistory {
    fun judgments(
        from: Instant,
        to: Instant,
    ): List<JudgmentInput>

    fun nasdaqReadings(
        from: Instant,
        to: Instant,
    ): List<IndicatorReading>
}

/** 일봉 공급. 운영에서는 토스 일봉이다(별도로 저장하지 않는다). */
fun interface BacktestBarSource {
    fun bars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar>
}

class BacktestRequestInvalid(
    message: String,
) : IllegalArgumentException(message)

/**
 * 저장된 입력으로 [Backtester]를 돌리고 결과를 저장한다. 범위는 [MAX_DAYS]일, 종목은 [MAX_SYMBOLS]개로 제한한다.
 * [priceOnly]가 켜지면 판정 조건을 보지 않고 일봉만 쓰며, 결과에 그 사실을 남긴다.
 *
 * 대상 종목은 규칙의 범위(scope)를 따른다 (ADR-0018 보강 5).
 * - 요청이 종목을 직접 적으면 그 종목만 쓴다(관심 종목 범위와 같은 방식).
 * - `INDEX_MEMBERS`, 가격만: 지수 구성 종목 가운데 비중이 큰 [RuleSet.selection]의 `backtestMembers`개(상한 [MAX_SYMBOLS]).
 * - `INDEX_MEMBERS`, 판정 포함: 저장된 판정 가운데 진입 조건을 채운 종목 중 구성 종목인 것(확률 순, 상한 [MAX_SYMBOLS]).
 * 구성 종목은 오늘 기준이다. 과거 시점의 구성이 아니라서 그 기간에 지수를 떠났거나 들어온 종목은 반영하지 못한다(시점 한계).
 * - `WATCHLIST`: 관심 종목.
 */
class BacktestRunner(
    private val rules: RuleSet,
    private val limits: TradingLimits,
    private val watchlist: WatchlistSource,
    private val bars: BacktestBarSource,
    private val history: StoredJudgmentHistory,
    private val store: BacktestResultStore,
    private val usdKrw: () -> BigDecimal,
    private val clock: Clock,
    private val membership: IndexMembershipSource = IndexMembershipSource { IndexMembership.EMPTY },
) {
    fun run(
        from: LocalDate,
        to: LocalDate,
        priceOnly: Boolean,
        symbols: List<String> = emptyList(),
    ): BacktestRecord {
        if (to.isBefore(from)) throw BacktestRequestInvalid("to must not be before from")
        if (Duration.between(from.atStartOfDay(), to.atStartOfDay()).toDays() > MAX_DAYS) {
            throw BacktestRequestInvalid("range is limited to $MAX_DAYS days")
        }
        val windowStart = from.minusDays(1).atTime(LocalTime.MIN).toInstant(ZoneOffset.UTC)
        val windowEnd = to.plusDays(1).atTime(LocalTime.MAX).toInstant(ZoneOffset.UTC)
        val judgments = if (priceOnly) emptyList() else history.judgments(windowStart, windowEnd)

        val explicit = symbols.map { parse(it) }.distinctBy { it.market to it.symbol }
        val useMembers = explicit.isEmpty() && rules.scope == TradingScope.INDEX_MEMBERS
        val members = if (useMembers) runCatching { membership.read() }.getOrDefault(IndexMembership.EMPTY) else IndexMembership.EMPTY
        val targets: List<Instrument> =
            when {
                explicit.isNotEmpty() -> explicit
                useMembers -> membersToTest(members, judgments, priceOnly)
                else -> watchlist.watchlist()
            }
        if (targets.isEmpty()) {
            throw BacktestRequestInvalid(
                if (useMembers) "no index members to test (members missing or stale, or no qualifying judgments)" else "watchlist is empty",
            )
        }
        if (targets.size > MAX_SYMBOLS) throw BacktestRequestInvalid("a backtest is limited to $MAX_SYMBOLS symbols")

        // 종목을 직접 적었으면 그 종목이 곧 매매 대상이다(구성 종목 여부를 따지지 않는다).
        val effective =
            rules.copy(
                priceOnly = priceOnly || rules.priceOnly,
                scope = if (useMembers) TradingScope.INDEX_MEMBERS else TradingScope.WATCHLIST,
            )
        val warmupFrom = from.minusDays(WARMUP_DAYS)
        val series =
            targets.mapNotNull { inst ->
                val list = bars.bars(inst.symbol, inst.market, warmupFrom, to)
                if (list.isEmpty()) null else BacktestSeries(inst.symbol, inst.market, list)
            }
        val nasdaq = if (priceOnly) emptyList() else history.nasdaqReadings(windowStart.minus(Duration.ofDays(2)), windowEnd)
        val result =
            Backtester().run(
                BacktestInput(
                    rules = effective,
                    limits = limits,
                    series = series,
                    judgments = judgments,
                    nasdaqReadings = nasdaq,
                    watchlist = if (useMembers) emptySet() else targets.map { it.symbol }.toSet(),
                    members = members,
                    usdKrw = runCatching { usdKrw() }.getOrDefault(BigDecimal("1400")),
                    from = from,
                    to = to,
                ),
            )
        val record = BacktestRecord(clock.instant(), effective.version, from, to, result, priceOnly)
        store.save(record)
        return record
    }

    private fun parse(raw: String): Instrument {
        val text = raw.trim().uppercase()
        // 한투 접두어(A005930)를 떼고 나서 시장을 짐작한다.
        val core = if (text.length == KR_WITH_PREFIX && text.startsWith("A")) text.substring(1) else text
        // 숫자만이면(앞의 0이 빠진 것까지) 국내 코드다.
        val market = if (core.isNotEmpty() && core.all { it.isDigit() }) Market.KR else Market.inferFrom(core)
        val symbol = SymbolForm.normalize(market, text) ?: throw BacktestRequestInvalid("not a symbol: '${text.take(20)}'")
        return Instrument(symbol, market, symbol.value)
    }

    /** 대상 구성 종목. 같은 선정 코드를 쓰므로 운영 엔진과 같은 기준이다. */
    private fun membersToTest(
        members: IndexMembership,
        judgments: List<JudgmentInput>,
        priceOnly: Boolean,
    ): List<Instrument> {
        val now = clock.instant()
        if (priceOnly) {
            return CandidateSelector
                .selectByWeight(rules, members, now, limit = minOf(rules.selection.backtestMembers, MAX_SYMBOLS))
                .candidates
                .map { Instrument(it.symbol, it.market, it.name) }
        }
        // 판정 포함: 기간 안에서 진입 조건(호재, 확률)을 채운 적이 있는 구성 종목. 시점 검사는 순환 안에서 따로 한다.
        val usable = CandidateSelector.normalize(judgments).filter { !it.withheld && !it.late && !it.backfill && it.actionable }
        return usable
            .filter { it.direction == JudgmentDirection.POSITIVE && it.probability >= rules.entry.minProbability }
            .sortedWith(compareByDescending<JudgmentInput> { it.probability }.thenByDescending { it.decidedAt }.thenBy { it.id })
            .mapNotNull { j -> members.member(j.market, j.symbol)?.let { Instrument(it.symbol, it.market, it.name) } }
            .distinctBy { it.market to it.symbol }
            .take(MAX_SYMBOLS)
    }

    companion object {
        const val MAX_DAYS = 120L
        const val MAX_SYMBOLS = 30
        const val WARMUP_DAYS = 45L
        private const val KR_WITH_PREFIX = 7
    }
}
