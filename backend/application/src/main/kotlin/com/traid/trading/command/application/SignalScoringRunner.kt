package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.trading.command.domain.service.MarketTrendGateService
import com.traid.trading.command.domain.service.SignalOutcomeService
import com.traid.trading.command.domain.vo.ChartSignal
import com.traid.trading.command.domain.vo.ChartSignalKind
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.MarketTrendDecision
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.ScoredSignal
import com.traid.trading.command.domain.vo.SignalOutcome
import com.traid.trading.command.domain.vo.SignalScoreSummary
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * 탐지된 신호 = 채점된 것([scored]) + 같은 종목의 앞 채점용 거래와 겹쳐 뺀 것([overlapping])
 * + 엔진도 사지 않았을 것([notEntered], 사유별) + 끝나지 않은 것([unfinished]) + 청산했지만 기준 수익률을 못 낸 것([unscored])
 * + 시장 추세 관문이 닫힌 날이라 사지 않은 것([trendGateBlocked], 사유별, [marketTrendGate]일 때만).
 * [summary]와 [exitRules]는 채점된 신호 모두로 내고, [signals]는 최근 것부터 일부만 남긴다([signalsTruncated]).
 */
data class SignalKindScore(
    val kind: ChartSignalKind,
    val ruleId: String,
    val summary: SignalScoreSummary,
    val detected: Int,
    val overlapping: Int,
    val notEntered: Map<String, Int>,
    val unfinished: Int,
    val unscored: Int,
    val scored: Int,
    val exitRules: Map<String, Int>,
    val signals: List<ScoredSignal>,
    val signalsTruncated: Boolean,
    val marketTrendGate: Boolean = false,
    val trendGateBlocked: Map<String, Int> = emptyMap(),
)

/**
 * [kinds]는 종류마다 관문을 끈 것과 켠 것이 차례로 있다(ADR-0033 2절). [indexBars]는 시장마다 받은 완결 지수 일봉 수이고,
 * [indexErrors]는 지수 일봉을 받지 못한 시장의 예외 종류다.
 */
data class SignalScoreRecord(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val targets: Int,
    val kinds: List<SignalKindScore>,
    val indexBars: Map<Market, Int> = emptyMap(),
    val indexErrors: Map<Market, String> = emptyMap(),
)

interface SignalScoreStore {
    fun save(record: SignalScoreRecord)

    fun latest(): SignalScoreRecord?
}

/**
 * 신호 채점(ADR-0033 1절, 설계 5.1). 가격만 쓴 백테스트와 같은 대상 종목의 일봉을 한 번 받아,
 * 날마다 그날까지의 완결 일봉으로 신호를 찾고, 종목·종류마다 [SignalOutcomeService.followInTurn]으로 채점한다(겹침 규칙은 거기에 있다).
 * 시장 추세 관문(설계 4절)을 끈 것과 켠 것을 같이 잰다. 켠 쪽은 신호 봉 날짜의 지수 종가가 이동평균 위가 아닌 신호를
 * 사지 않은 것으로 빼고 나서 겹침을 다시 센다(엔진이 그날 사지 않으면 다음 신호를 막지 않는 것과 같다).
 * 이 클래스는 일봉 받기, 탐지, 집계, 저장만 한다. 한도와 보유 수는 보지 않는다.
 * 구성 종목은 오늘 기준이다(생존 편향). 체결은 낙관적이다.
 */
class SignalScoringRunner(
    private val backtests: BacktestRunner,
    private val store: SignalScoreStore,
    private val clock: Clock,
    private val listLimit: Int = MAX_LISTED_SIGNALS,
    private val detectors: (RuleSet) -> List<ChartSignalDetector> = ChartSignalDetector::all,
) {
    fun run(
        from: LocalDate? = null,
        to: LocalDate? = null,
    ): SignalScoreRecord {
        val (start, end) = MeasurementRange.resolve(from, to, clock)
        val prepared = backtests.prepare(start, end, priceOnly = true, maxDays = MeasurementRange.MAX_DAYS)
        val rules = prepared.rules
        val found = detectors(rules)
        val series = MeasurementRange.completedOnly(backtests.fetch(prepared, start.minusDays(WARMUP_DAYS), end), clock)
        val fetched = backtests.fetchIndexes(prepared, start.minusDays(WARMUP_DAYS), end)
        val indexes = MeasurementRange.completedIndexes(fetched.bars, clock)
        val trend = TrendLookup(rules, indexes)
        val names = prepared.targets.associateBy { it.market to it.symbol }
        val byDate: Map<Market, List<Map<LocalDate, DailyCandle>>> =
            series.groupBy({ it.market }, { s -> s.bars.associate { it.date to it.toCandle() } })

        val ungated = found.associateWith { mutableListOf<Pair<ChartSignal, SignalOutcome>>() }
        val gated = found.associateWith { mutableListOf<Pair<ChartSignal, SignalOutcome>>() }
        val blocked = found.associateWith { linkedMapOf<String, Int>() }
        for (s in series) {
            MeasurementRange.checkInterrupted()
            val target = names[s.market to s.symbol] ?: Instrument(s.symbol, s.market, s.symbol.value)
            val candles = s.bars.map { it.toCandle() }
            for (detector in found) {
                val signals =
                    candles.indices
                        .filter { i -> !candles[i].date.isBefore(start) && !candles[i].date.isAfter(end) }
                        .mapNotNull { i -> detector.detect(target, candles.subList(maxOf(0, i + 1 - detector.lookbackBars), i + 1)) }
                ungated.getValue(detector) += SignalOutcomeService.followInTurn(rules, signals, candles)
                val passed =
                    signals.filter { signal ->
                        val decision = trend.at(signal.market, signal.barDate)
                        decision.reason?.let { blocked.getValue(detector).merge(it, 1, Int::plus) }
                        decision.open
                    }
                gated.getValue(detector) += SignalOutcomeService.followInTurn(rules, passed, candles)
            }
        }

        val kinds =
            found.flatMap { detector ->
                val blockedCount = blocked.getValue(detector).values.sum()
                listOf(
                    score(detector, ungated.getValue(detector), byDate, start, end, gate = false, blocked = emptyMap(), extraDetected = 0),
                    score(
                        detector,
                        gated.getValue(detector),
                        byDate,
                        start,
                        end,
                        gate = true,
                        blocked = blocked.getValue(detector).toSortedMap(),
                        extraDetected = blockedCount,
                    ),
                )
            }
        val record =
            SignalScoreRecord(
                clock.instant(),
                rules.version,
                start,
                end,
                prepared.targets.size,
                kinds,
                indexes.mapValues { it.value.size }.toSortedMap(),
                fetched.errors,
            )
        store.save(record)
        return record
    }

    private fun score(
        detector: ChartSignalDetector,
        list: List<Pair<ChartSignal, SignalOutcome>>,
        byDate: Map<Market, List<Map<LocalDate, DailyCandle>>>,
        start: LocalDate,
        end: LocalDate,
        gate: Boolean,
        blocked: Map<String, Int>,
        extraDetected: Int,
    ): SignalKindScore {
        val closed = list.mapNotNull { (signal, outcome) -> (outcome as? SignalOutcome.Closed)?.let { signal to it } }
        val scored =
            closed.mapNotNull { (signal, outcome) ->
                SignalOutcomeService
                    .equalWeightReturnPct(byDate[signal.market].orEmpty(), outcome.entryDate, outcome.exitDate, outcome.exitPoint)
                    ?.let { ScoredSignal(signal.kind, signal.hitId, signal.symbol, signal.market, signal.barDate, outcome, it) }
            }
        val recent =
            scored.sortedWith(
                compareByDescending<ScoredSignal> { it.barDate }.thenBy { it.market }.thenBy { it.symbol.value },
            )
        return SignalKindScore(
            kind = detector.kind,
            ruleId = detector.ruleId,
            summary = SignalScoreSummary.of(scored.map { it.barDate to it.excessOverMembersPct }, start, end),
            detected = list.size + extraDetected,
            overlapping = list.count { it.second == SignalOutcome.Overlapping },
            notEntered =
                list
                    .mapNotNull { (it.second as? SignalOutcome.NotEntered)?.reason }
                    .groupingBy { it }
                    .eachCount()
                    .toSortedMap(),
            unfinished = list.count { it.second == SignalOutcome.Unfinished },
            unscored = closed.size - scored.size,
            scored = scored.size,
            exitRules = scored.groupingBy { it.outcome.exitRuleId }.eachCount().toSortedMap(),
            signals = recent.take(listLimit),
            signalsTruncated = recent.size > listLimit,
            marketTrendGate = gate,
            trendGateBlocked = blocked,
        )
    }

    /** 신호 봉 날짜가 그 시장의 마지막 완결일이다. 다음 거래일 시가에 사므로 그때 관문이 보는 지수 봉과 같다. */
    private class TrendLookup(
        rules: RuleSet,
        indexes: Map<Market, List<DailyBar>>,
    ) {
        private val gate = rules.marketTrendGate.copy(enabled = true)
        private val closes = indexes.mapValues { (_, bars) -> bars.map { DailyClose(it.date, it.close) } }
        private val memo = HashMap<Pair<Market, LocalDate>, MarketTrendDecision>()

        fun at(
            market: Market,
            date: LocalDate,
        ): MarketTrendDecision = memo.getOrPut(market to date) { MarketTrendGateService.decide(gate, closes[market].orEmpty(), date) }
    }

    private fun DailyBar.toCandle() = DailyCandle(date, open, high, low, close, volume)

    companion object {
        /** 결과(응답, result_json)에 남기는 신호 목록의 종류별 상한. 통계는 채점된 신호 모두로 낸다. */
        const val MAX_LISTED_SIGNALS = 500

        /** 돌파·눌림목 탐지의 일봉 90개(약 130일)와 지수 60일 이동평균을 기간 첫날부터 채운다. */
        const val WARMUP_DAYS = BacktestRunner.LEVEL_WARMUP_DAYS
    }
}
