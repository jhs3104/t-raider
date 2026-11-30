package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.application.IndexMembershipSource
import com.traid.trading.command.domain.CandidateSelector
import com.traid.trading.command.domain.ExitPolicy
import com.traid.trading.command.domain.IndexMembership
import com.traid.trading.command.domain.IndicatorReading
import com.traid.trading.command.domain.JudgmentInput
import com.traid.trading.command.domain.RuleSet
import com.traid.trading.command.domain.RuleSetValidator
import com.traid.trading.command.domain.SelectionOptions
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
 * 저장된 입력으로 [Backtester]를 돌리고 결과를 저장한다. 범위는 [MAX_DAYS]일, 종목은 직접 적으면 [MAX_SYMBOLS]개, 지수 구성 종목이면 [MAX_MEMBER_SYMBOLS]개로 제한한다.
 * [priceOnly]가 켜지면 판정 조건을 보지 않고 일봉만 쓰며, 결과에 그 사실을 남긴다.
 *
 * 대상 종목은 규칙의 범위(scope)를 따른다 (ADR-0018 보강 5).
 * - 요청이 종목을 직접 적으면 그 종목만 쓴다(관심 종목 범위와 같은 방식).
 * - `INDEX_MEMBERS`, 가격만: 지수 구성 종목 가운데 비중이 큰 [RuleSet.selection]의 `backtestMembers`개(상한 [MAX_MEMBER_SYMBOLS], 시장마다 [MAX_MEMBERS_PER_MARKET]).
 * - `INDEX_MEMBERS`, 판정 포함: 저장된 판정 가운데 진입 조건을 채운 종목 중 구성 종목인 것(확률 순, 상한 [MAX_MEMBER_SYMBOLS]).
 * 구성 종목은 오늘 기준이다. 과거 시점의 구성이 아니라서 그 기간에 지수를 떠났거나 들어온 종목은 반영하지 못한다(시점 한계).
 * - `WATCHLIST`: 관심 종목.
 */
class BacktestRunner(
    private val liveRules: RuleSet,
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
        entryPaths: List<String>? = null,
        exitPolicy: String? = null,
        /** 판정 경로의 차트 거름망(ADR-0024)을 이 실행에서만 켜거나 끈다. null이면 규칙 파일대로다. */
        chartFilter: Boolean? = null,
    ): BacktestRecord {
        // 이 한 번의 실행에만 쓰는 사본이다. 운영 규칙([liveRules])과 규칙 파일은 건드리지 않는다.
        val rules = variantOf(entryPaths, exitPolicy, chartFilter)
        if (to.isBefore(from)) throw BacktestRequestInvalid("to must not be before from")
        if (Duration.between(from.atStartOfDay(), to.atStartOfDay()).toDays() > MAX_DAYS) {
            throw BacktestRequestInvalid("range is limited to $MAX_DAYS days")
        }
        val windowStart = from.minusDays(1).atTime(LocalTime.MIN).toInstant(ZoneOffset.UTC)
        val windowEnd = to.plusDays(1).atTime(LocalTime.MAX).toInstant(ZoneOffset.UTC)
        val judgments = if (priceOnly) emptyList() else history.judgments(windowStart, windowEnd)

        // 종목을 직접 적은 요청도 상한을 먼저 본다(모두 해석하기 전에).
        if (symbols.size > MAX_SYMBOLS) throw BacktestRequestInvalid("a backtest with explicit symbols is limited to $MAX_SYMBOLS symbols")
        val explicit = symbols.map { parse(it) }.distinctBy { it.market to it.symbol }
        val useMembers = explicit.isEmpty() && rules.scope == TradingScope.INDEX_MEMBERS
        // 구성 종목의 최신성은 실행 시각(오늘) 기준으로 시장마다 본다. 쓸 수 있는 시장이 없으면 거절한다. 낡은 시장의 종목은 쓰지 않는다.
        val members =
            if (useMembers) {
                val now = clock.instant()
                val read = runCatching { membership.read() }.getOrDefault(IndexMembership.EMPTY)
                val status = Market.entries.map { read.assess(it, now, rules.selection.membershipMaxAge) }
                if (status.none { it.usable }) {
                    throw BacktestRequestInvalid(
                        "index members are missing or stale: " + status.joinToString("; ") { it.reason ?: "${it.market} ok" },
                    )
                }
                read.fresh(now, rules.selection.membershipMaxAge)
            } else {
                IndexMembership.EMPTY
            }
        val targets: List<Instrument> =
            when {
                explicit.isNotEmpty() -> explicit
                useMembers -> membersToTest(rules, members, judgments, priceOnly)
                else -> watchlist.watchlist()
            }
        if (targets.isEmpty()) {
            throw BacktestRequestInvalid(
                if (useMembers) "no index members to test (no qualifying judgments among current members)" else "watchlist is empty",
            )
        }
        // 지수 구성 종목으로 고르면 시장마다 100개(합계 200개)까지, 직접 적은 종목과 관심 종목은 30개까지다.
        val cap = if (useMembers) MAX_MEMBER_SYMBOLS else MAX_SYMBOLS
        if (targets.size > cap) throw BacktestRequestInvalid("a backtest is limited to $cap symbols")

        // 종목을 직접 적었으면 그 종목이 곧 매매 대상이다(구성 종목 여부를 따지지 않는다).
        val effective =
            rules.copy(
                priceOnly = priceOnly || rules.priceOnly,
                scope = if (useMembers) TradingScope.INDEX_MEMBERS else TradingScope.WATCHLIST,
            )
        // 변형을 요청했으면 범위까지 적용한 규칙을 같은 검증기로 다시 본다(예: 돌파 경로는 지수 구성 종목 범위가 필요하다).
        if (entryPaths != null || exitPolicy != null || chartFilter != null) {
            rejectProblems(RuleSetValidator.problems(effective, limits, backtestVariant = true))
        }
        // 지지·저항선과 ATR을 계산하는 규칙은 앞쪽 일봉이 더 필요하다.
        val needsLevels =
            effective.breakout.enabled || effective.rebound.enabled || (effective.entry.enabled && effective.judgmentNeedsCandles)
        val warmup = if (needsLevels) LEVEL_WARMUP_DAYS else WARMUP_DAYS
        val warmupFrom = from.minusDays(warmup)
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
        val byPath = exitPolicyByPath(effective)
        val record =
            BacktestRecord(
                clock.instant(),
                effective.version,
                from,
                to,
                result,
                priceOnly,
                entryPaths = enabledPaths(effective),
                exitPolicy = uniformPolicy(byPath),
                exitByPath = byPath,
                chartFilter = effective.entry.enabled && effective.entry.chartFilter.enabled,
            )
        store.save(record)
        return record
    }

    /**
     * 요청한 진입 경로, 청산 방식, 차트 거름망을 적용한 규칙 사본. 적지 않은 경로는 끄고 적은 경로는 켠다.
     * 반등 경로(`entry.rebound`, ADR-0024)는 여기서만 켤 수 있다: 규칙 파일에서는 켤 수 없고 운영 엔진은 이 경로를 읽지 않는다.
     * 차트 거름망은 판정 경로에만 걸리므로, 판정 경로를 끈 실행에서 켜 달라는 요청은 거절한다.
     * 청산 방식을 적으면 이 실행의 모든 경로가 그 정책을 따른다(규칙 파일의 경로별 정책을 덮어쓴다). 적지 않으면 경로마다 규칙 파일대로다.
     * 모르는 경로, 빈 목록, 모르는 청산 방식은 거절한다. 검증기가 거절하는 조합도 거절한다.
     */
    private fun variantOf(
        entryPaths: List<String>?,
        exitPolicy: String?,
        chartFilter: Boolean?,
    ): RuleSet {
        var copy = liveRules
        if (entryPaths != null) {
            val known = listOf(liveRules.entry.id, liveRules.breakout.id, liveRules.rebound.id)
            if (entryPaths.isEmpty()) throw BacktestRequestInvalid("진입 경로를 하나 이상 골라야 합니다 (${known.joinToString(", ")})")
            val wanted = entryPaths.map { it.trim() }.toSet()
            val unknown = wanted.filter { it !in known }
            if (unknown.isNotEmpty()) {
                throw BacktestRequestInvalid(
                    "알 수 없는 진입 경로입니다: ${unknown.joinToString(", ") { it.take(40) }} (쓸 수 있는 값: ${known.joinToString(", ")})",
                )
            }
            copy =
                copy.copy(
                    entry = copy.entry.copy(enabled = copy.entry.id in wanted),
                    breakout = copy.breakout.copy(enabled = copy.breakout.id in wanted),
                    rebound = copy.rebound.copy(enabled = copy.rebound.id in wanted),
                )
        }
        if (chartFilter != null) {
            if (chartFilter && !copy.entry.enabled) throw BacktestRequestInvalid(CHART_FILTER_NEEDS_JUDGMENT_PATH)
            copy = copy.copy(entry = copy.entry.copy(chartFilter = copy.entry.chartFilter.copy(enabled = chartFilter)))
        }
        if (exitPolicy != null) {
            val policy =
                ExitPolicy.entries.firstOrNull { it.name == exitPolicy.trim().uppercase() }
                    ?: throw BacktestRequestInvalid("알 수 없는 매도 방식입니다: '${exitPolicy.take(20)}' (FIXED 또는 LEVEL)")
            // 이 실행에서는 모든 경로가 같은 청산 정책을 따른다(규칙 파일의 경로별 정책을 덮어쓴다).
            copy = copy.withExitPolicyForAllPaths(policy)
        }
        if (copy !== liveRules) {
            rejectProblems(RuleSetValidator.problems(copy, limits, backtestVariant = true))
        }
        return copy
    }

    private fun rejectProblems(problems: List<String>) {
        if (problems.isEmpty()) return
        throw BacktestRequestInvalid(
            "이 규칙 조합으로는 백테스트를 돌릴 수 없습니다: " +
                problems.joinToString("; ") {
                    when {
                        it.startsWith("breakout.enabled requires scope") -> BREAKOUT_NEEDS_MEMBERS
                        it.startsWith("rebound.enabled requires scope") -> REBOUND_NEEDS_MEMBERS
                        else -> it
                    }
                },
        )
    }

    /** 켠 경로마다 새로 연 보유 종목이 따르는 청산 정책. 변형으로 덮어쓰지 않았으면 규칙 파일의 경로별 정책이다. */
    private fun exitPolicyByPath(r: RuleSet): Map<String, ExitPolicy> =
        buildMap {
            if (r.entry.enabled) put(r.entry.id, r.entry.exitPolicy)
            if (r.breakout.enabled) put(r.breakout.id, r.breakout.exitPolicy)
            if (r.rebound.enabled) put(r.rebound.id, r.rebound.exitPolicy)
        }

    /** 켠 경로가 모두 같은 정책이면 그 정책, 경로마다 다르면 null(경로별 값은 [BacktestRecord.exitByPath]에 있다). */
    private fun uniformPolicy(byPath: Map<String, ExitPolicy>): ExitPolicy? = byPath.values.distinct().singleOrNull()

    private fun enabledPaths(r: RuleSet): List<String> =
        listOfNotNull(
            r.entry.id.takeIf { r.entry.enabled },
            r.breakout.id.takeIf { r.breakout.enabled },
            r.rebound.id.takeIf { r.rebound.enabled },
        )

    private fun parse(raw: String): Instrument {
        val (market, symbol) = SymbolForm.parseAny(raw) ?: throw BacktestRequestInvalid("not a symbol: '${raw.trim().take(20)}'")
        return Instrument(symbol, market, symbol.value)
    }

    /** 대상 구성 종목. 같은 선정 코드를 쓰므로 운영 엔진과 같은 기준이다. */
    private fun membersToTest(
        rules: RuleSet,
        members: IndexMembership,
        judgments: List<JudgmentInput>,
        priceOnly: Boolean,
    ): List<Instrument> {
        val now = clock.instant()
        // 판정 경로를 껐으면 판정으로 고를 종목이 없으므로 비중 순으로 고른다(돌파 경로와 반등 경로는 가격만 본다).
        if (priceOnly || !rules.entry.enabled) {
            return CandidateSelector
                .selectByWeight(rules, members, now, limit = minOf(rules.selection.backtestMembers, MAX_MEMBER_SYMBOLS))
                .candidates
                .map { Instrument(it.symbol, it.market, it.name) }
        }
        // 판정 포함: 운영 엔진의 진입 후보와 같은 진입 조건([CandidateSelector.qualifiedAnyTime])을 기간 안 판정에 적용한다.
        // 시점 검사(기준 시간)는 순환 안에서 따로 한다. 확률이 높은 순이다.
        return CandidateSelector
            .qualifiedAnyTime(rules, CandidateSelector.normalize(judgments))
            .mapNotNull { j -> members.member(j.market, j.symbol)?.let { Instrument(it.symbol, it.market, it.name) } }
            .distinctBy { it.market to it.symbol }
            // 가격만 볼 때와 같이 시장마다 MAX_MEMBERS_PER_MARKET개까지(확률 순에서 먼저 나온 것부터).
            .let { all ->
                val perMarket = HashMap<Market, Int>()
                all.filter { perMarket.merge(it.market, 1, Int::plus)!! <= MAX_MEMBERS_PER_MARKET }
            }.take(MAX_MEMBER_SYMBOLS)
    }

    companion object {
        const val BREAKOUT_NEEDS_MEMBERS = "돌파 경로는 종목을 직접 적지 않은 지수 구성 종목 범위에서만 돌릴 수 있습니다"
        const val REBOUND_NEEDS_MEMBERS = "반등 경로는 종목을 직접 적지 않은 지수 구성 종목 범위에서만 돌릴 수 있습니다"
        const val CHART_FILTER_NEEDS_JUDGMENT_PATH = "차트 거름망은 판정 경로에만 걸립니다. 판정 경로를 켠 실행에서만 켤 수 있습니다"
        const val MAX_DAYS = 120L

        /** 종목을 직접 적거나 관심 종목을 쓸 때의 상한. */
        const val MAX_SYMBOLS = 30

        /** 지수 구성 종목으로 고를 때의 상한: 시장마다 [MAX_MEMBERS_PER_MARKET]개, 합계 200개. */
        const val MAX_MEMBERS_PER_MARKET = SelectionOptions.BACKTEST_MAX_PER_MARKET
        const val MAX_MEMBER_SYMBOLS = SelectionOptions.BACKTEST_MAX
        const val WARMUP_DAYS = 45L
        const val LEVEL_WARMUP_DAYS = 150L
    }
}
