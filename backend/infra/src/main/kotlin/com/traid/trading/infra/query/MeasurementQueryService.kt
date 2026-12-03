package com.traid.trading.infra.query

import com.traid.trading.command.application.RollingBacktestStore
import com.traid.trading.command.application.SignalScoreStore
import com.traid.trading.command.domain.vo.SignalScoreSummary
import com.traid.trading.query.MeasurementQuery
import com.traid.trading.query.RollingBacktestView
import com.traid.trading.query.RollingWindowView
import com.traid.trading.query.ScoredSignalView
import com.traid.trading.query.SignalKindScoreView
import com.traid.trading.query.SignalScoreView

class MeasurementQueryService(
    private val scores: SignalScoreStore,
    private val rolling: RollingBacktestStore,
) : MeasurementQuery {
    override fun latestSignalScore(): SignalScoreView? =
        scores.latest()?.let { r ->
            SignalScoreView(
                r.ranAt,
                r.ruleSetVersion,
                r.from,
                r.to,
                r.targets,
                r.kinds.map { k ->
                    val s = k.summary
                    SignalKindScoreView(
                        kind = k.kind.name,
                        ruleId = k.ruleId,
                        signals = s.signals,
                        days = s.days,
                        meanExcessOverMembersPct = s.meanExcessOverMembersPct,
                        ci95LowerPct = s.ci95LowerPct,
                        ci95UpperPct = s.ci95UpperPct,
                        firstHalfMeanPct = s.firstHalfMeanPct,
                        secondHalfMeanPct = s.secondHalfMeanPct,
                        minSignals = SignalScoreSummary.MIN_SIGNALS,
                        passed = s.passed,
                        detected = k.detected,
                        overlapping = k.overlapping,
                        notEntered = k.notEntered,
                        notEnteredTotal = k.notEntered.values.sum(),
                        unfinished = k.unfinished,
                        unscored = k.unscored,
                        exitRules = k.exitRules,
                        scored =
                            k.signals.map {
                                val o = it.outcome
                                ScoredSignalView(
                                    it.symbol.value,
                                    it.market,
                                    it.barDate,
                                    o.entryDate,
                                    o.entryPrice,
                                    o.plan.stop,
                                    o.plan.target,
                                    o.exitDate,
                                    o.exitPoint.name,
                                    o.exitPrice,
                                    o.exitRuleId,
                                    o.heldTradingDays,
                                    o.netReturnPct,
                                    it.membersReturnPct,
                                    it.excessOverMembersPct,
                                )
                            },
                        scoredTruncated = k.signalsTruncated,
                    )
                },
                SIGNAL_NOTE,
            )
        }

    override fun latestRollingBacktest(): RollingBacktestView? =
        rolling.latest()?.let { r ->
            val s = r.summary
            RollingBacktestView(
                ranAt = r.ranAt,
                ruleSetVersion = r.ruleSetVersion,
                from = r.from,
                to = r.to,
                entryPaths = r.entryPaths,
                exitByPath = r.exitByPath.mapValues { it.value.name },
                chartFilter = r.chartFilter,
                windowDays = r.windowDays,
                stepTradingDays = r.stepTradingDays,
                windowCount = s.windows,
                positiveWindows = s.positiveWindows,
                medianNetPnlKrw = s.medianNetPnlKrw,
                medianMaxDrawdownKrw = s.medianMaxDrawdownKrw,
                drawdownLimitKrw = s.drawdownLimitKrw,
                medianPositive = s.medianPositive,
                mostlyPositive = s.mostlyPositive,
                drawdownWithinLimit = s.drawdownWithinLimit,
                passed = s.passed,
                windows = r.windows.map { RollingWindowView(it.from, it.to, it.tradeCount, it.netPnlKrw, it.maxDrawdownKrw, it.winRate) },
                note = ROLLING_NOTE,
            )
        }

    private companion object {
        const val SIGNAL_NOTE =
            "PRICE-ONLY signal scoring: every signal is followed on its own (no limits), " +
                "one scoring trade per symbol and kind at a time, " +
                "bought at the next open, " +
                "exited at opens and closes only. Returns are net of round-trip costs minus an equal-weight hold of the scored members. " +
                "Members are today's index members (survivorship bias); fills are optimistic."
        const val ROLLING_NOTE =
            "PRICE-ONLY rolling backtest: the engine's cycle with limits over overlapping windows. " +
                "Windows overlap, so this is not a statistical test. Members are today's index members; fills are optimistic."
    }
}
