package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.trading.command.domain.service.SignalOutcomeService
import com.traid.trading.command.domain.vo.ChartSignal
import com.traid.trading.command.domain.vo.ChartSignalKind
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.ScoredSignal
import com.traid.trading.command.domain.vo.SignalOutcome
import com.traid.trading.command.domain.vo.SignalScoreSummary
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * 탐지된 신호 = 채점된 것([scored]) + 같은 종목의 앞 채점용 거래와 겹쳐 뺀 것([overlapping])
 * + 엔진도 사지 않았을 것([notEntered], 사유별) + 끝나지 않은 것([unfinished]) + 청산했지만 기준 수익률을 못 낸 것([unscored]).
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
)

data class SignalScoreRecord(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate,
    val to: LocalDate,
    val targets: Int,
    val kinds: List<SignalKindScore>,
)

interface SignalScoreStore {
    fun save(record: SignalScoreRecord)

    fun latest(): SignalScoreRecord?
}

/**
 * 신호 채점(ADR-0033 1절, 설계 5.1). 가격만 쓴 백테스트와 같은 대상 종목의 일봉을 한 번 받아,
 * 날마다 그날까지의 완결 일봉으로 신호를 찾고, 종목·종류마다 [SignalOutcomeService.followInTurn]으로 채점한다(겹침 규칙은 거기에 있다).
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
        val names = prepared.targets.associateBy { it.market to it.symbol }
        val byDate: Map<Market, List<Map<LocalDate, DailyCandle>>> =
            series.groupBy({ it.market }, { s -> s.bars.associate { it.date to it.toCandle() } })

        val outcomes = found.associateWith { mutableListOf<Pair<ChartSignal, SignalOutcome>>() }
        for (s in series) {
            MeasurementRange.checkInterrupted()
            val target = names[s.market to s.symbol] ?: Instrument(s.symbol, s.market, s.symbol.value)
            val candles = s.bars.map { it.toCandle() }
            for (detector in found) {
                val signals =
                    candles.indices
                        .filter { i -> !candles[i].date.isBefore(start) && !candles[i].date.isAfter(end) }
                        .mapNotNull { i -> detector.detect(target, candles.subList(maxOf(0, i + 1 - detector.lookbackBars), i + 1)) }
                outcomes.getValue(detector) += SignalOutcomeService.followInTurn(rules, signals, candles)
            }
        }

        val kinds =
            found.map { detector ->
                val list = outcomes.getValue(detector)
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
                SignalKindScore(
                    kind = detector.kind,
                    ruleId = detector.ruleId,
                    summary = SignalScoreSummary.of(scored.map { it.barDate to it.excessOverMembersPct }, start, end),
                    detected = list.size,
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
                )
            }
        val record = SignalScoreRecord(clock.instant(), rules.version, start, end, prepared.targets.size, kinds)
        store.save(record)
        return record
    }

    private fun DailyBar.toCandle() = DailyCandle(date, open, high, low, close, volume)

    companion object {
        /** 결과(응답, result_json)에 남기는 신호 목록의 종류별 상한. 통계는 채점된 신호 모두로 낸다. */
        const val MAX_LISTED_SIGNALS = 500

        /** 돌파 탐지의 일봉 90개(약 130일)를 기간 첫날부터 채운다. */
        const val WARMUP_DAYS = BacktestRunner.LEVEL_WARMUP_DAYS
    }
}
