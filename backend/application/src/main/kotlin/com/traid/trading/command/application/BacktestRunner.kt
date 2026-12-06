package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.CandidateSelectorService
import com.traid.trading.command.domain.service.RuleSetValidatorService
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SelectionOptions
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** 시점 기준 계약 뷰. 운영 시작 뒤 것만 있다. */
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

/** 운영에서는 토스 일봉이다(따로 저장하지 않는다). */
fun interface BacktestBarSource {
    fun bars(
        symbol: Symbol,
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar>
}

/** 시장 추세 관문(ADR-0033, 설계 4절)의 지수 일봉. 운영에서는 토스의 KOSPI 지표 일봉과 SPY 일봉이다(따로 저장하지 않는다). */
fun interface IndexBarSource {
    fun bars(
        market: Market,
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar>
}

class BacktestRequestInvalid(
    message: String,
) : IllegalArgumentException(message)

/** [BacktestRunner.prepare]가 정한 한 번의 실행. 두 측정(ADR-0033)도 같은 대상과 규칙 사본을 쓴다. */
internal class PreparedBacktest(
    val rules: RuleSet,
    val limits: TradingLimits,
    val priceOnly: Boolean,
    val targets: List<Instrument>,
    val useMembers: Boolean,
    val members: IndexMembership,
    val judgments: List<JudgmentInput>,
    val windowStart: Instant,
    val windowEnd: Instant,
    val warmupDays: Long,
    val usdKrw: BigDecimal,
)

/**
 * 대상 종목은 규칙의 범위를 따른다(ADR-0018 보강 5).
 * 구성 종목은 오늘 기준이다. 그 기간에 지수를 떠났거나 들어온 종목은 반영하지 못한다(시점 한계).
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
    /** 받지 못한 시장은 관문이 닫힌다(모르면 사지 않는다). */
    private val indexBars: IndexBarSource = IndexBarSource { _, _, _ -> emptyList() },
) {
    private val log = org.slf4j.LoggerFactory.getLogger(BacktestRunner::class.java)

    fun run(
        from: LocalDate,
        to: LocalDate,
        priceOnly: Boolean,
        symbols: List<String> = emptyList(),
        entryPaths: List<String>? = null,
        exitPolicy: String? = null,
        chartFilter: Boolean? = null,
    ): BacktestRecord {
        val prepared = prepare(from, to, priceOnly, symbols, entryPaths, exitPolicy, chartFilter, MAX_DAYS)
        val series = fetch(prepared, from.minusDays(prepared.warmupDays), to)
        val result = backtest(prepared, series, from, to)
        val effective = prepared.rules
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
                chartFilter = chartFilterOn(effective),
            )
        store.save(record)
        return record
    }

    /** 요청을 검사하고 이 실행의 규칙 사본과 대상 종목을 정한다. 일봉은 받지 않는다. */
    internal fun prepare(
        from: LocalDate,
        to: LocalDate,
        priceOnly: Boolean,
        symbols: List<String> = emptyList(),
        entryPaths: List<String>? = null,
        exitPolicy: String? = null,
        chartFilter: Boolean? = null,
        maxDays: Long,
        marketTrendGate: Boolean? = null,
    ): PreparedBacktest {
        // 이 실행에만 쓰는 사본이다. 운영 규칙([liveRules])과 규칙 파일은 건드리지 않는다.
        val rules = variantOf(entryPaths, exitPolicy, chartFilter, marketTrendGate)
        if (to.isBefore(from)) throw BacktestRequestInvalid("to must not be before from")
        if (Duration.between(from.atStartOfDay(), to.atStartOfDay()).toDays() > maxDays) {
            throw BacktestRequestInvalid("range is limited to $maxDays days")
        }
        val windowStart = from.minusDays(1).atTime(LocalTime.MIN).toInstant(ZoneOffset.UTC)
        val windowEnd = to.plusDays(1).atTime(LocalTime.MAX).toInstant(ZoneOffset.UTC)
        val judgments = if (priceOnly) emptyList() else history.judgments(windowStart, windowEnd)

        if (symbols.size > MAX_SYMBOLS) throw BacktestRequestInvalid("a backtest with explicit symbols is limited to $MAX_SYMBOLS symbols")
        val explicit = symbols.map { parse(it) }.distinctBy { it.market to it.symbol }
        val useMembers = explicit.isEmpty() && rules.scope == TradingScope.INDEX_MEMBERS
        // 구성 종목의 최신성은 오늘 기준으로 시장마다 본다. 낡은 시장의 종목은 쓰지 않는다.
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
        val cap = if (useMembers) MAX_MEMBER_SYMBOLS else MAX_SYMBOLS
        if (targets.size > cap) throw BacktestRequestInvalid("a backtest is limited to $cap symbols")

        // 뉴스 관문은 판정이 쌓인 뒤로만 있어 되돌려 잴 수 없다(설계 4절). 백테스트는 관문 없이 돌리고, 관문은 막힌 후보 기록으로 따로 잰다.
        val effective =
            rules.copy(
                priceOnly = priceOnly || rules.priceOnly,
                scope = if (useMembers) TradingScope.INDEX_MEMBERS else TradingScope.WATCHLIST,
                entryNewsGate = rules.entryNewsGate.copy(enabled = false),
            )
        if (entryPaths != null || exitPolicy != null || chartFilter != null || marketTrendGate != null) {
            rejectProblems(RuleSetValidatorService.problems(effective, limits, backtestVariant = true))
        }
        val needsLevels =
            effective.breakout.enabled ||
                effective.rebound.enabled ||
                effective.pullback.enabled ||
                (effective.entry.enabled && effective.judgmentNeedsCandles)
        return PreparedBacktest(
            rules = effective,
            limits = limits,
            priceOnly = priceOnly,
            targets = targets,
            useMembers = useMembers,
            members = members,
            judgments = judgments,
            windowStart = windowStart,
            windowEnd = windowEnd,
            warmupDays = if (needsLevels) LEVEL_WARMUP_DAYS else WARMUP_DAYS,
            usdKrw = runCatching { usdKrw() }.getOrDefault(BigDecimal("1400")),
        )
    }

    /** 대상 종목마다 한 번 받는다. 받은 일봉이 없는 종목은 뺀다. */
    internal fun fetch(
        prepared: PreparedBacktest,
        from: LocalDate,
        to: LocalDate,
    ): List<BacktestSeries> = fetchBars(prepared.targets, from, to)

    /** 공시 신호 채점(ADR-0034)은 채점 대상이 아니라 국내 구성 종목 전체의 일봉을 받는다. */
    internal fun fetchBars(
        instruments: List<Instrument>,
        from: LocalDate,
        to: LocalDate,
    ): List<BacktestSeries> =
        instruments.mapNotNull { inst ->
            if (Thread.currentThread().isInterrupted) throw InterruptedException("backtest cancelled")
            val list = bars.bars(inst.symbol, inst.market, from, to)
            if (list.isEmpty()) null else BacktestSeries(inst.symbol, inst.market, list)
        }

    /**
     * 대상 종목이 있는 시장마다 지수 일봉을 한 번 받는다. 받지 못한 시장은 비워 두고, 그러면 관문을 켠 실행에서 그 시장은 사지 않는다.
     * 받지 못한 까닭은 측정 결과에 남는다. 오류 메시지에 비밀값이 섞이지 않게 예외 종류만 남긴다.
     */
    internal fun fetchIndexes(
        prepared: PreparedBacktest,
        from: LocalDate,
        to: LocalDate,
    ): IndexFetch {
        val errors = sortedMapOf<Market, String>()
        val bars =
            prepared.targets
                .map { it.market }
                .distinct()
                .sorted()
                .associateWith { market ->
                    if (Thread.currentThread().isInterrupted) throw InterruptedException("backtest cancelled")
                    try {
                        indexBars.bars(market, from, to).sortedBy { it.date }
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: Exception) {
                        log.warn("index daily bars for {} unavailable: {}", market, e.javaClass.simpleName)
                        errors[market] = e.javaClass.simpleName
                        emptyList()
                    }
                }
        return IndexFetch(bars, errors)
    }

    internal fun backtest(
        prepared: PreparedBacktest,
        series: List<BacktestSeries>,
        from: LocalDate,
        to: LocalDate,
        indexSeries: Map<Market, List<DailyBar>> = emptyMap(),
    ): BacktestResult {
        val nasdaq =
            if (prepared.priceOnly) {
                emptyList()
            } else {
                history.nasdaqReadings(prepared.windowStart.minus(Duration.ofDays(2)), prepared.windowEnd)
            }
        return Backtester().run(
            BacktestInput(
                rules = prepared.rules,
                limits = limits,
                series = series,
                judgments = prepared.judgments,
                nasdaqReadings = nasdaq,
                watchlist = if (prepared.useMembers) emptySet() else prepared.targets.map { it.symbol }.toSet(),
                members = prepared.members,
                usdKrw = prepared.usdKrw,
                from = from,
                to = to,
                indexSeries = indexSeries,
            ),
        )
    }

    /**
     * 반등 경로(`entry.rebound`, ADR-0024), 눌림목 경로(`entry.pullback`)와 시장 추세 관문(ADR-0033)은 여기서만 켤 수 있다. 규칙 파일에서는 켤 수 없고 운영 엔진은 이 경로를 읽지 않는다.
     * 차트 거름망은 판정 경로에만 걸리므로, 판정 경로를 끈 실행에서 켜 달라는 요청은 거절한다.
     */
    private fun variantOf(
        entryPaths: List<String>?,
        exitPolicy: String?,
        chartFilter: Boolean?,
        marketTrendGate: Boolean?,
    ): RuleSet {
        var copy = liveRules
        if (entryPaths != null) {
            val known = listOf(liveRules.entry.id, liveRules.breakout.id, liveRules.pullback.id, liveRules.rebound.id)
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
                    pullback = copy.pullback.copy(enabled = copy.pullback.id in wanted),
                )
        }
        if (marketTrendGate != null) {
            copy = copy.copy(marketTrendGate = copy.marketTrendGate.copy(enabled = marketTrendGate))
        }
        if (chartFilter != null) {
            if (chartFilter && !copy.entry.enabled) throw BacktestRequestInvalid(CHART_FILTER_NEEDS_JUDGMENT_PATH)
            copy = copy.copy(entry = copy.entry.copy(chartFilter = copy.entry.chartFilter.copy(enabled = chartFilter)))
        }
        if (exitPolicy != null) {
            val policy =
                ExitPolicy.entries.firstOrNull { it.name == exitPolicy.trim().uppercase() }
                    ?: throw BacktestRequestInvalid("알 수 없는 매도 방식입니다: '${exitPolicy.take(20)}' (FIXED 또는 LEVEL)")
            copy = copy.withExitPolicyForAllPaths(policy)
        }
        if (copy !== liveRules) {
            rejectProblems(RuleSetValidatorService.problems(copy, limits, backtestVariant = true))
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
                        it.startsWith("pullback.enabled requires scope") -> PULLBACK_NEEDS_MEMBERS
                        else -> it
                    }
                },
        )
    }

    internal fun exitPolicyByPath(r: RuleSet): Map<String, ExitPolicy> =
        buildMap {
            if (r.entry.enabled) put(r.entry.id, r.entry.exitPolicy)
            if (r.breakout.enabled) put(r.breakout.id, r.breakout.exitPolicy)
            if (r.pullback.enabled) put(r.pullback.id, r.pullback.exitPolicy)
            if (r.rebound.enabled) put(r.rebound.id, r.rebound.exitPolicy)
        }

    internal fun uniformPolicy(byPath: Map<String, ExitPolicy>): ExitPolicy? = byPath.values.distinct().singleOrNull()

    internal fun enabledPaths(r: RuleSet): List<String> =
        listOfNotNull(
            r.entry.id.takeIf { r.entry.enabled },
            r.breakout.id.takeIf { r.breakout.enabled },
            r.pullback.id.takeIf { r.pullback.enabled },
            r.rebound.id.takeIf { r.rebound.enabled },
        )

    internal fun chartFilterOn(r: RuleSet): Boolean = r.entry.enabled && r.entry.chartFilter.enabled

    private fun parse(raw: String): Instrument {
        val (market, symbol) = Symbol.parseAny(raw) ?: throw BacktestRequestInvalid("not a symbol: '${raw.trim().take(20)}'")
        return Instrument(symbol, market, symbol.value)
    }

    private fun membersToTest(
        rules: RuleSet,
        members: IndexMembership,
        judgments: List<JudgmentInput>,
        priceOnly: Boolean,
    ): List<Instrument> {
        val now = clock.instant()
        if (priceOnly || !rules.entry.enabled) {
            return CandidateSelectorService
                .selectByWeight(rules, members, now, limit = minOf(rules.selection.backtestMembers, MAX_MEMBER_SYMBOLS))
                .candidates
                .map { Instrument(it.symbol, it.market, it.name) }
        }
        // 운영 엔진과 같은 진입 조건([CandidateSelectorService.qualifiedAnyTime])을 쓴다. 시점 검사는 순환 안에서 따로 한다.
        return CandidateSelectorService
            .qualifiedAnyTime(rules, CandidateSelectorService.normalize(judgments))
            .mapNotNull { j -> members.member(j.market, j.symbol)?.let { Instrument(it.symbol, it.market, it.name) } }
            .distinctBy { it.market to it.symbol }
            .let { all ->
                val perMarket = HashMap<Market, Int>()
                all.filter { perMarket.merge(it.market, 1, Int::plus)!! <= MAX_MEMBERS_PER_MARKET }
            }.take(MAX_MEMBER_SYMBOLS)
    }

    companion object {
        const val BREAKOUT_NEEDS_MEMBERS = "돌파 경로는 종목을 직접 적지 않은 지수 구성 종목 범위에서만 돌릴 수 있습니다"
        const val REBOUND_NEEDS_MEMBERS = "반등 경로는 종목을 직접 적지 않은 지수 구성 종목 범위에서만 돌릴 수 있습니다"
        const val PULLBACK_NEEDS_MEMBERS = "눌림목 경로는 종목을 직접 적지 않은 지수 구성 종목 범위에서만 돌릴 수 있습니다"
        const val CHART_FILTER_NEEDS_JUDGMENT_PATH = "차트 거름망은 판정 경로에만 걸립니다. 판정 경로를 켠 실행에서만 켤 수 있습니다"
        const val MAX_DAYS = 120L

        const val MAX_SYMBOLS = 30

        const val MAX_MEMBERS_PER_MARKET = SelectionOptions.BACKTEST_MAX_PER_MARKET
        const val MAX_MEMBER_SYMBOLS = SelectionOptions.BACKTEST_MAX
        const val WARMUP_DAYS = 45L
        const val LEVEL_WARMUP_DAYS = 150L
    }
}

/** 시장마다 받은 지수 일봉과, 받지 못한 시장의 예외 종류. */
data class IndexFetch(
    val bars: Map<Market, List<DailyBar>>,
    val errors: Map<Market, String>,
)
