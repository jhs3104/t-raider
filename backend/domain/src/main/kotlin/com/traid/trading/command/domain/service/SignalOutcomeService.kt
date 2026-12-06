package com.traid.trading.command.domain.service

import com.traid.common.MarketSessions
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.ChartSignal
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PricePoint
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.SignalOutcome
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate

/**
 * 신호 하나를 지지선 청산 계획대로 끝까지 따라간다(ADR-0033 신호 채점). 한도와 보유 수는 보지 않는다.
 * `Backtester`와 같은 가정이다: 다음 거래일 시가에 사고(계획은 그 지정가로 세운다),
 * 일중 고저는 보지 않고 시가·종가에서만 청산이 발동한다. 추적 손절은 전날까지의 종가로 올린다.
 * 진입한 시가에서는 청산을 보지 않는다. 청산 규칙과 순서는 엔진과 같은 [RuleEvaluatorService.firedExitRules]다(손절, 목표, 최대 보유).
 */
object SignalOutcomeService {
    private val HUNDRED = BigDecimal(100)

    /** [after]는 신호 봉 다음 거래일부터의 같은 종목 일봉이다. */
    fun follow(
        rules: RuleSet,
        signal: ChartSignal,
        after: List<DailyCandle>,
    ): SignalOutcome {
        val entryBar = after.firstOrNull() ?: return SignalOutcome.Unfinished
        val limit = RuleEvaluatorService.entryLimitPrice(rules, signal.market, entryBar.open)
        if (entryBar.open > limit) return SignalOutcome.NotEntered(Rejection.NOT_FILLED_AT_OPEN)
        val (plan, maxHolding) =
            when (signal) {
                is ChartSignal.Breakout ->
                    (
                        LevelPlannerService.breakoutPlan(rules.levelExits, rules.breakout, signal.hit, limit)
                            ?: return SignalOutcome.NotEntered(Rejection.NO_ROOM)
                    ) to rules.breakout.maxHoldingTradingDays
                is ChartSignal.Pullback -> {
                    if (limit <= BigDecimal.valueOf(signal.hit.pullbackLow)) return SignalOutcome.NotEntered(Rejection.BELOW_PULLBACK_LOW)
                    (
                        LevelPlannerService.pullbackPlan(rules.levelExits, rules.pullback, signal.hit, limit)
                            ?: return SignalOutcome.NotEntered(Rejection.NO_ROOM)
                    ) to rules.pullback.maxHoldingTradingDays
                }
                is ChartSignal.Rebound ->
                    (
                        LevelPlannerService.reboundPlan(rules.levelExits, signal.hit, limit)
                            ?: return SignalOutcome.NotEntered(Rejection.BELOW_REBOUND_LOW)
                    ) to rules.rebound.maxHoldingTradingDays
            }
        // 엔진이 주문 입력 스냅샷에서 보유 종목으로 옮기는 값과 같다(ATR은 소수 넷째 자리로 남는다).
        var position =
            Position(
                book = PaperBook.RULES,
                symbol = signal.symbol,
                market = signal.market,
                quantity = 1,
                avgCost = entryBar.open,
                entryFee = BigDecimal.ZERO,
                openedAt = MarketSessions.regularSession(signal.market, entryBar.date).first.toInstant(),
                entryRuleId =
                    when (signal) {
                        is ChartSignal.Breakout -> rules.breakout.id
                        is ChartSignal.Pullback -> rules.pullback.id
                        is ChartSignal.Rebound -> rules.rebound.id
                    },
                entryOrderId = OrderId(signal.hitId),
                exitPolicy = ExitPolicy.LEVEL,
                stopPrice = plan.stop,
                targetPrice = plan.target,
                entryAtr = BigDecimal.valueOf(signal.atr).setScale(4, RoundingMode.HALF_UP),
                highestClose = entryBar.open,
                maxHoldingTradingDays = maxHolding,
            )
        for ((i, bar) in after.withIndex()) {
            if (i > 0) {
                val closes = after.subList(0, i).map { DailyClose(it.date, it.close) }
                TrailingStopService.update(rules.levelExits, position, closes)?.let { position = it }
            }
            val points = if (i == 0) listOf(PricePoint.CLOSE) else listOf(PricePoint.OPEN, PricePoint.CLOSE)
            for (point in points) {
                val price = if (point == PricePoint.OPEN) bar.open else bar.close
                val ruleId = RuleEvaluatorService.firedExitRules(rules, position, price, heldDays = i).firstOrNull() ?: continue
                val gross = price.subtract(entryBar.open).multiply(HUNDRED).divide(entryBar.open, MathContext.DECIMAL64)
                return SignalOutcome.Closed(
                    entryDate = entryBar.date,
                    entryPrice = entryBar.open,
                    plan = plan,
                    exitDate = bar.date,
                    exitPoint = point,
                    exitPrice = price,
                    exitRuleId = ruleId,
                    heldTradingDays = i,
                    grossReturnPct = gross,
                    netReturnPct = gross.subtract(rules.costs.roundTripPct(signal.market)),
                )
            }
        }
        return SignalOutcome.Unfinished
    }

    /**
     * 한 종목·한 종류의 신호를 날짜순으로 채점한다. 엔진이 보유 중에는 다시 사지 않는 것처럼, 앞 채점용 거래가 청산되는 날
     * (그날 포함)까지 난 신호는 [SignalOutcome.Overlapping]이다. 사지 않은 신호는 다음 신호를 막지 않고, 끝나지 않은 거래는 끝까지 막는다.
     * [candles]는 그 종목의 일봉 전체다. 신호마다 신호 봉 다음 날부터의 봉만 [follow]에 넘긴다.
     */
    fun followInTurn(
        rules: RuleSet,
        signals: List<ChartSignal>,
        candles: List<DailyCandle>,
    ): List<Pair<ChartSignal, SignalOutcome>> {
        require(signals.distinctBy { Triple(it.kind, it.market, it.symbol) }.size <= 1) { "one symbol and one kind at a time" }
        var heldThrough: LocalDate? = null
        return signals.sortedBy { it.barDate }.map { signal ->
            val held = heldThrough
            if (held != null && !signal.barDate.isAfter(held)) return@map signal to SignalOutcome.Overlapping
            val outcome = follow(rules, signal, candles.filter { it.date.isAfter(signal.barDate) })
            when (outcome) {
                is SignalOutcome.Closed -> heldThrough = outcome.exitDate
                SignalOutcome.Unfinished -> heldThrough = LocalDate.MAX
                is SignalOutcome.NotEntered, SignalOutcome.Overlapping -> Unit
            }
            signal to outcome
        }
    }

    /** 진입일 시가에 사서 청산 시점 가격까지 든 수익률(퍼센트)을, 두 가격이 다 있는 종목끼리 똑같이 나눠 평균한다. */
    fun equalWeightReturnPct(
        members: Collection<Map<LocalDate, DailyCandle>>,
        entryDate: LocalDate,
        exitDate: LocalDate,
        exitPoint: PricePoint,
    ): BigDecimal? {
        val returns =
            members.mapNotNull { bars ->
                val entry = bars[entryDate]?.open?.takeIf { it.signum() > 0 } ?: return@mapNotNull null
                val exitBar = bars[exitDate] ?: return@mapNotNull null
                val exit = if (exitPoint == PricePoint.OPEN) exitBar.open else exitBar.close
                exit.subtract(entry).multiply(HUNDRED).divide(entry, MathContext.DECIMAL64)
            }
        if (returns.isEmpty()) return null
        return returns.fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(returns.size), MathContext.DECIMAL64)
    }
}
