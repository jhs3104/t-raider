package com.traid.trading.infra.query

import com.traid.trading.command.application.DisclosureCountStore
import com.traid.trading.command.application.DisclosureScoreStore
import com.traid.trading.command.application.RollingBacktestStore
import com.traid.trading.command.application.SignalScoreStore
import com.traid.trading.command.domain.vo.DisclosureConfidence
import com.traid.trading.command.domain.vo.SignalScoreSummary
import com.traid.trading.query.DisclosureCountView
import com.traid.trading.query.DisclosureFetchFailureView
import com.traid.trading.query.DisclosureGroupCountView
import com.traid.trading.query.DisclosureKindScoreView
import com.traid.trading.query.DisclosureNameCountView
import com.traid.trading.query.DisclosureScoreView
import com.traid.trading.query.MeasurementQuery
import com.traid.trading.query.RollingBacktestView
import com.traid.trading.query.RollingRunView
import com.traid.trading.query.RollingWindowView
import com.traid.trading.query.ScoredDisclosureView
import com.traid.trading.query.ScoredSignalView
import com.traid.trading.query.SignalKindScoreView
import com.traid.trading.query.SignalScoreView

class MeasurementQueryService(
    private val scores: SignalScoreStore,
    private val rolling: RollingBacktestStore,
    private val disclosureCounts: DisclosureCountStore,
    private val disclosureScores: DisclosureScoreStore,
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
                        marketTrendGate = k.marketTrendGate,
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
                        trendGateBlocked = k.trendGateBlocked,
                        trendGateBlockedTotal = k.trendGateBlocked.values.sum(),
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
                r.indexBars.mapKeys { it.key.name },
                r.indexErrors.mapKeys { it.key.name },
                SIGNAL_NOTE,
            )
        }

    override fun latestRollingBacktest(): RollingBacktestView? =
        rolling.latest()?.let { r ->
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
                runs =
                    r.runs.map { run ->
                        val s = run.summary
                        RollingRunView(
                            marketTrendGate = run.marketTrendGate,
                            windowCount = s.windows,
                            positiveWindows = s.positiveWindows,
                            medianNetPnlKrw = s.medianNetPnlKrw,
                            medianMaxDrawdownKrw = s.medianMaxDrawdownKrw,
                            drawdownLimitKrw = s.drawdownLimitKrw,
                            medianPositive = s.medianPositive,
                            mostlyPositive = s.mostlyPositive,
                            drawdownWithinLimit = s.drawdownWithinLimit,
                            passed = s.passed,
                            windows =
                                run.windows.map {
                                    RollingWindowView(it.from, it.to, it.tradeCount, it.netPnlKrw, it.maxDrawdownKrw, it.winRate)
                                },
                        )
                    },
                indexBars = r.indexBars.mapKeys { it.key.name },
                indexErrors = r.indexErrors.mapKeys { it.key.name },
                note = ROLLING_NOTE,
            )
        }

    override fun latestDisclosureCount(): DisclosureCountView? =
        disclosureCounts.latest()?.let { r ->
            DisclosureCountView(
                ranAt = r.ranAt,
                ruleSetVersion = r.ruleSetVersion,
                from = r.from,
                to = r.to,
                complete = r.failures.isEmpty(),
                calls = r.calls,
                windowsPlanned = r.windowsPlanned,
                windowsFetched = r.windowsFetched,
                rows = r.rows,
                stored = r.stored,
                failures = r.failures.map { DisclosureFetchFailureView(it.windowFrom, it.windowTo, it.page, it.reason) },
                groups =
                    r.groups.map { g ->
                        DisclosureGroupCountView(
                            g.group.name,
                            g.symbols,
                            g.counts.mapKeys { it.key.name },
                            g.byYear.mapKeys { it.key.name },
                        )
                    },
                names = r.names.map { DisclosureNameCountView(it.name, it.count, it.tagged, it.kind?.name) },
                namesTruncated = r.namesTruncated,
                nameKeywords = r.nameKeywords,
                note = DISCLOSURE_NOTE,
            )
        }

    override fun latestDisclosureScore(): DisclosureScoreView? =
        disclosureScores.latest()?.let { r ->
            DisclosureScoreView(
                ranAt = r.ranAt,
                ruleSetVersion = r.ruleSetVersion,
                kindRuleVersion = r.kindRuleVersion,
                from = r.from,
                to = r.to,
                targets = r.targets,
                targetsWithBars = r.targetsWithBars,
                disclosures = r.disclosures,
                outsideTargets = r.outsideTargets,
                kinds =
                    r.kinds.map { k ->
                        val s = k.summary
                        DisclosureKindScoreView(
                            kind = k.kind.name,
                            use = k.criteria.use.name,
                            minSignals = k.criteria.minSignals,
                            confidencePct =
                                when (k.criteria.confidence) {
                                    DisclosureConfidence.CI95 -> "95"
                                    DisclosureConfidence.CI975 -> "97.5"
                                },
                            bothHalves = k.criteria.bothHalves,
                            checks = k.criteria.checks(s),
                            passed = k.passed,
                            signals = s.signals,
                            days = s.days,
                            meanExcessOverMembersPct = s.meanExcessOverMembersPct,
                            ci95LowerPct = s.ci95LowerPct,
                            ci95UpperPct = s.ci95UpperPct,
                            ci975LowerPct = s.ci975LowerPct,
                            ci975UpperPct = s.ci975UpperPct,
                            firstHalfMeanPct = s.firstHalfMeanPct,
                            secondHalfMeanPct = s.secondHalfMeanPct,
                            detected = k.detected,
                            overlapping = k.overlapping,
                            unfinished = k.unfinished,
                            withoutBars = k.withoutBars,
                            entryMissing = k.entryMissing,
                            unscored = k.unscored,
                            exits = k.exits,
                            scored =
                                k.signals.map {
                                    val o = it.outcome
                                    ScoredDisclosureView(
                                        it.signal.rceptNo,
                                        it.signal.symbol.value,
                                        it.signal.receivedOn,
                                        o.entryDate,
                                        o.entryPrice,
                                        o.stopPrice,
                                        o.exitDate,
                                        o.exitPoint.name,
                                        o.exitPrice,
                                        o.exit.name,
                                        o.heldTradingDays,
                                        o.netReturnPct,
                                        it.membersReturnPct,
                                        it.excessOverMembersPct,
                                    )
                                },
                            scoredTruncated = k.signalsTruncated,
                        )
                    },
                note = DISCLOSURE_SCORE_NOTE,
            )
        }

    private companion object {
        const val DISCLOSURE_SCORE_NOTE =
            "DISCLOSURE signal scoring (ADR-0034 stage 2): stored KR disclosures of the current kind rule version only, " +
                "today's KOSPI 200 members (survivorship bias). Bought at the open of the first trading day after the receipt date " +
                "(DART gives no time, so the receipt-day bar is never used); a symbol without a bar on that market day is not bought " +
                "(entryMissing); stop -5% on opens and closes only; sold at the close of the 20th trading day counting the entry day; " +
                "no target. Intervals and halves group by entry date. " +
                "One scoring trade per kind and symbol at a time. Returns are net of round-trip costs minus an equal-weight hold " +
                "of the KR members. Entry candidates need 300 signals, a positive mean, a 97.5% lower bound above 0 and both halves " +
                "positive; DILUTION (gate) needs 30 signals, a negative mean and a 95% upper bound below 0. Fills are optimistic."
        const val DISCLOSURE_NOTE =
            "COUNTS ONLY: no prices or returns were looked at (ADR-0034 stage 1). " +
                "Kinds come from exact report names after NFKC and whitespace removal; " +
                "names with a leading tag such as [기재정정] are not signals. " +
                "Index members and scoring targets are today's (survivorship bias). " +
                "The name table lists every report name containing a keyword, classified or not, to find spelling variants."
        const val SIGNAL_NOTE =
            "PRICE-ONLY signal scoring: every signal is followed on its own (no limits), " +
                "one scoring trade per symbol and kind at a time, " +
                "bought at the next open, " +
                "exited at opens and closes only. Returns are net of round-trip costs minus an equal-weight hold of the scored members. " +
                "Members are today's index members (survivorship bias); fills are optimistic. " +
                "With marketTrendGate a signal is not bought when the index (KR: KOSPI, US: SPY) did not close above its 60-day average " +
                "on the signal bar, or when that index bar is missing."
        const val ROLLING_NOTE =
            "PRICE-ONLY rolling backtest: the engine's cycle with limits over overlapping windows. " +
                "Windows overlap, so this is not a statistical test. Members are today's index members; fills are optimistic. " +
                "With marketTrendGate no new buy is made in a market whose index (KR: KOSPI, US: SPY) last completed close " +
                "is not above its 60-day average, or whose index bars are missing."
    }
}
