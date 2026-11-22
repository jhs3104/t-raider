package com.traid.trading.infra

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.evaluation.query.ModelCheckGateQuery
import com.traid.trading.command.domain.GoLiveGate
import com.traid.trading.command.domain.JudgmentSampleFacts
import com.traid.trading.command.domain.ModelCheckFacts
import com.traid.trading.command.domain.PaperFacts
import com.traid.trading.query.GoLiveCriterionView
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.GoLiveGateView
import com.traid.trading.query.TradingQuery
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration

/**
 * 실거래 통과 기준(ADR-0016)의 진행. 숫자만 모아서 도메인의 [GoLiveGate]에 넘기고, 판단(기준 숫자와 "채웠다"의 정의)은 도메인이 한다.
 * 읽기 전용이다.
 */
class GoLiveGateService(
    private val modelCheck: ModelCheckGateQuery,
    private val samples: GoLiveSampleQuery,
    private val trading: TradingQuery,
    private val primaryModel: () -> String,
    private val costKrPct: () -> BigDecimal,
    private val costUsPct: () -> BigDecimal,
    private val clock: Clock,
) : GoLiveGateQuery {
    override fun gate(): GoLiveGateView {
        val check =
            runCatching {
                modelCheck.status()
            }.getOrNull()?.let { ModelCheckFacts(it.labeledKr, it.labeledUs, it.targetPerMarket, it.done) }

        val model = primaryModel()
        val sample = runCatching { samples.primaryModelSample(model, GoLiveGate.MIN_PROBABILITY, costKrPct(), costUsPct()) }.getOrNull()
        val sampleFacts =
            JudgmentSampleFacts(
                modelId = model,
                scored = sample?.scored ?: 0,
                meanNetExcess5d = sample?.meanNetExcess5d,
                ci95LowerNetExcess5d = sample?.ci95LowerNetExcess5d,
                distinctSymbols = sample?.distinctSymbols ?: 0,
                distinctDays = sample?.distinctDays ?: 0,
                costKrPct = costKrPct(),
                costUsPct = costUsPct(),
            )

        val stats = trading.paperStats()
        val paper =
            PaperFacts(
                paperDays = stats.firstOrderAt?.let { Duration.between(it, clock.instant()).toDays() } ?: 0L,
                firstOrder = stats.firstOrderAt?.toString(),
                ordersTotal = stats.ordersTotal,
                closedTrades = stats.closedTrades,
                netPnlKrw = stats.netPnlKrw,
                ordersWithoutRecord = stats.ordersWithoutRecord,
                pendingFxSettlements = stats.pendingFxSettlements,
            )

        val criteria = GoLiveGate.evaluate(check, sampleFacts, paper)
        return GoLiveGateView(
            criteria.map { GoLiveCriterionView(it.id, it.title, it.current, it.target, it.unit, it.met, it.note) },
            GoLiveGate.allMet(criteria),
        )
    }
}
