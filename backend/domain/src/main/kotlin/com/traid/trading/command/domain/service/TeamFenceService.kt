package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TeamAction
import com.traid.trading.command.domain.vo.TeamDecisionInput
import com.traid.trading.command.domain.vo.TeamFenceOutcome
import com.traid.trading.command.domain.vo.TeamRule
import com.traid.trading.command.domain.vo.TradingLimits
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate

/**
 * TEAM 장부의 울타리(ADR-0037 6절). 팀 결정 하나를 주문 의도나 거절로 바꾼다.
 * 한도(하루 손실, 하루 주문 수, 보유 종목 수, 종목당 금액)는 여기서 보지 않고 [LimitCheckService]가 TEAM 장부로 센다.
 * 청산은 보호 손절(보유 종목에 거는 보호 주문), 최대 보유, 팀의 sell뿐이다. RULES의 추적 손절·목표가 청산은 쓰지 않는다.
 */
object TeamFenceService {
    const val BUY = "team.buy"
    const val SELL = "team.sell"
    const val MAX_HOLDING = "team.max_holding"

    private val HUNDRED = BigDecimal(100)

    /**
     * 같은 (시장, 종목)에 유효한 결정이 둘 이상이면 가장 늦게 정한 것만 남긴다(ADR-0038 4절). 정해진 회의와 사건 회의의 결정이 겹칠 수 있다.
     * 결정 시각이 같으면 결정 ID가 큰 쪽이다. 남은 것은 (결정 시각, 결정 ID, 줄 번호) 순이다.
     */
    fun latestPerSymbol(decisions: List<TeamDecisionInput>): List<TeamDecisionInput> {
        val order = compareBy<TeamDecisionInput>({ it.decidedAt }, { it.decisionId }, { it.seq })
        return decisions
            .groupBy { it.market to it.symbol }
            .values
            .map { it.maxWith(order) }
            .sortedWith(order)
    }

    fun decide(
        team: TeamRule,
        limits: TradingLimits,
        decision: TeamDecisionInput,
        portfolio: Portfolio,
        /** 엔진과 같은 대상 종목(지수 구성 종목이나 관심 종목) 안인가. 매수에만 본다. */
        inScope: Boolean,
        marketOpen: Boolean,
        snapshot: SymbolSnapshot?,
        /** 원화 환율. 국내는 1이고, 미국에서 모르면 null이다. */
        fx: BigDecimal?,
        /** 이미 주문을 낸 결정 항목([TeamDecisionInput.key]). 거절된 주문도 든다. */
        usedKeys: Set<String>,
        ruleSetVersion: String,
        now: Instant,
    ): TeamFenceOutcome {
        require(portfolio.book == PaperBook.TEAM) { "team decisions trade the TEAM book, not ${portfolio.book}" }
        if (!now.isBefore(decision.validUntil) || decision.decidedAt.isAfter(now)) {
            return TeamFenceOutcome.Rejected(Rejection.TEAM_DECISION_EXPIRED)
        }
        if (decision.key in usedKeys) return TeamFenceOutcome.Rejected(Rejection.TEAM_DECISION_USED)
        if (portfolio.isUnresolved(decision.market, decision.symbol)) return TeamFenceOutcome.Rejected(Rejection.ALREADY_HELD_OR_OPEN)
        val position = portfolio.position(decision.market, decision.symbol)
        if (position != null && position.market != decision.market) return TeamFenceOutcome.Rejected(Rejection.MARKET_MISMATCH)
        return when (decision.action) {
            TeamAction.HOLD ->
                position?.let { extendBeforeClose(team, it, snapshot, decision, now) } ?: TeamFenceOutcome.NoOrder
            TeamAction.BUY ->
                if (position != null) {
                    // 보유 중이면 더 사지 않는다. 계속 들겠다는 뜻으로 보고 최대 보유만 늘린다.
                    extendBeforeClose(team, position, snapshot, decision, now)
                } else {
                    buy(team, limits, decision, portfolio, inScope, marketOpen, snapshot, fx, ruleSetVersion, now)
                }
            TeamAction.SELL -> sell(limits, decision, portfolio, position, marketOpen, snapshot, ruleSetVersion, now)
        }
    }

    /** 최대 보유(ADR-0037 6절)가 지났으면 전부 파는 청산 의도. 팀이 꺼져 있어도 TEAM 보유 종목에는 돈다. */
    fun maxHoldingExit(
        team: TeamRule,
        limits: TradingLimits,
        position: Position,
        snapshot: SymbolSnapshot,
        portfolio: Portfolio,
        ruleSetVersion: String,
        now: Instant,
    ): OrderIntent? {
        require(position.book == PaperBook.TEAM && portfolio.book == PaperBook.TEAM) { "max holding of the TEAM book only" }
        if (portfolio.hasOpenSell(position.market, position.symbol) || portfolio.isUnresolved(position.market, position.symbol)) return null
        val held = RuleEvaluatorService.tradingDaysHeld(position, snapshot, now)
        val max = position.maxHoldingTradingDays ?: team.maxHoldingTradingDays
        if (held < max) return null
        val limit = sellLimit(limits, position.market, snapshot.lastPrice)
        return OrderIntent(
            book = PaperBook.TEAM,
            ruleId = MAX_HOLDING,
            kind = OrderKind.EXIT,
            symbol = position.symbol,
            market = position.market,
            side = Side.SELL,
            quantity = position.quantity,
            limitPrice = limit,
            lastPrice = snapshot.lastPrice,
            notionalKrw = null,
            snapshot =
                InputSnapshot(
                    now,
                    sortedMapOf(
                        "avgCost" to position.avgCost.toPlainString(),
                        "lastPrice" to snapshot.lastPrice.toPlainString(),
                        "heldTradingDays" to held.toString(),
                        PlanKeys.MAX_HOLDING to max.toString(),
                        "ruleSetVersion" to ruleSetVersion,
                    ),
                ),
        )
    }

    /**
     * 최대 보유는 결정한 매매일의 장 마감 전까지만 늘린다(장 시작 전 포함). 장 마감에 사건 회의의 결정이 끝나면 그것에 가려졌던
     * 장전 결정이 다시 유효해지는데(ADR-0038 4절), 그 결정이 마감 뒤에 최대 보유를 늘리면 팀이 장중에 바꾼 뜻을 되돌린다.
     */
    private fun extendBeforeClose(
        team: TeamRule,
        position: Position,
        snapshot: SymbolSnapshot?,
        decision: TeamDecisionInput,
        now: Instant,
    ): TeamFenceOutcome {
        val decisionDate = MarketSessions.tradingDateOf(decision.market, decision.decidedAt)
        val close = MarketSessions.regularSession(decision.market, decisionDate).second.toInstant()
        if (!now.isBefore(close)) return TeamFenceOutcome.NoOrder
        return extend(team, position, snapshot?.closes.orEmpty(), decision.decidedAt)
    }

    /** 결정 시각을 기준으로 늘리므로, 같은 결정이 여러 순환에 읽혀도 한 번 늘린 것과 같다. 줄이지는 않는다. */
    fun extend(
        team: TeamRule,
        position: Position,
        closes: List<DailyClose>,
        decidedAt: Instant,
    ): TeamFenceOutcome {
        val current = position.maxHoldingTradingDays ?: team.maxHoldingTradingDays
        val decisionDate = MarketSessions.tradingDateOf(position.market, decidedAt)
        // 일봉을 받지 못했으면 보유 일수를 셀 수 없다. 다음 순환에서 다시 본다.
        if (decisionDate.isAfter(position.openedOn()) && closes.isEmpty()) return TeamFenceOutcome.NoOrder
        val next = heldOn(position, closes, decisionDate) + team.maxHoldingTradingDays
        return if (next > current) {
            TeamFenceOutcome.Extend(position.copy(maxHoldingTradingDays = next), current, next)
        } else {
            TeamFenceOutcome.NoOrder
        }
    }

    /** [RuleEvaluatorService.tradingDaysHeld]와 같은 셈을 [date] 기준으로 한다. */
    private fun heldOn(
        position: Position,
        closes: List<DailyClose>,
        date: LocalDate,
    ): Int {
        val entryDate = position.openedOn()
        if (!date.isAfter(entryDate)) return 0
        return closes.count { it.date.isAfter(entryDate) && it.date.isBefore(date) } + 1
    }

    private fun buy(
        team: TeamRule,
        limits: TradingLimits,
        d: TeamDecisionInput,
        portfolio: Portfolio,
        inScope: Boolean,
        marketOpen: Boolean,
        snapshot: SymbolSnapshot?,
        fx: BigDecimal?,
        ruleSetVersion: String,
        now: Instant,
    ): TeamFenceOutcome {
        if (!inScope) return TeamFenceOutcome.Rejected(Rejection.OUT_OF_SCOPE)
        if (!marketOpen) return TeamFenceOutcome.Rejected(Rejection.MARKET_CLOSED)
        if (portfolio.hasOpenBuy(d.market, d.symbol) || portfolio.hasOpenSell(d.market, d.symbol)) {
            return TeamFenceOutcome.Rejected(Rejection.ALREADY_HELD_OR_OPEN)
        }
        if (snapshot == null || snapshot.lastPrice.signum() <= 0) return TeamFenceOutcome.Rejected(Rejection.NO_QUOTE)
        if (fx == null) return TeamFenceOutcome.Rejected(Rejection.NO_FX)
        val weight = d.targetWeight
        if (weight > BigDecimal.ONE) return TeamFenceOutcome.Rejected(Rejection.TEAM_WEIGHT_OUT_OF_RANGE, "target weight $weight")
        if (weight.signum() <= 0) return TeamFenceOutcome.Rejected(Rejection.TOO_SMALL, "target weight $weight")
        val last = snapshot.lastPrice
        // 아래로 맞춰서 가격 범위 검사(limits.priceBandPct)를 반올림으로 넘지 않게 한다.
        val limit =
            last
                .multiply(BigDecimal.ONE.add(limits.priceBandPct.divide(HUNDRED, MathContext.DECIMAL64)))
                .roundTo(d.market, RoundingMode.DOWN)
        val budgetNative = weight.multiply(limits.perSymbolMaxKrw).divide(fx, MathContext.DECIMAL64)
        val quantity = budgetNative.divide(limit, 0, RoundingMode.DOWN).toInt()
        if (quantity < 1) return TeamFenceOutcome.Rejected(Rejection.TOO_SMALL, "weight $weight of ${limits.perSymbolMaxKrw} KRW at $limit")
        // 주문 시점의 추정이다. 보유 종목의 손절은 체결 뒤 평균 체결가로 다시 정한다(PositionBookService).
        val (stop, stopSource) = protectiveStop(team, d.market, d.stopPrice, last)
        val values =
            sortedMapOf(
                PlanKeys.TEAM_DECISION_ID to d.decisionId,
                PlanKeys.TEAM_MEETING_ID to d.meetingId,
                PlanKeys.TEAM_DECISION_SEQ to d.seq.toString(),
                PlanKeys.EXIT_POLICY to ExitPolicy.LEVEL.name,
                PlanKeys.STOP_PRICE to stop.toPlainString(),
                PlanKeys.MAX_HOLDING to team.maxHoldingTradingDays.toString(),
                "stopSource" to stopSource,
                PlanKeys.TEAM_MIN_STOP_PCT to team.minStopPct.toPlainString(),
                PlanKeys.TEAM_MAX_STOP_PCT to team.maxStopPct.toPlainString(),
                PlanKeys.TEAM_DEFAULT_STOP_PCT to team.defaultStopPct.toPlainString(),
                "targetWeight" to weight.toPlainString(),
                "teamHoldingDays" to d.holdingDays.toString(),
                "lastPrice" to last.toPlainString(),
                "decidedAt" to d.decidedAt.toString(),
                "validUntil" to d.validUntil.toString(),
                "ruleSetVersion" to ruleSetVersion,
            )
        d.stopPrice?.let { values[PlanKeys.TEAM_STOP_PRICE] = it.toPlainString() }
        // 팀의 목표가는 기록만 한다. TEAM 보유 종목은 목표가로 팔지 않는다.
        d.targetPrice?.let { values["teamTargetPrice"] = it.toPlainString() }
        return TeamFenceOutcome.Submit(
            OrderIntent(
                book = PaperBook.TEAM,
                ruleId = BUY,
                kind = OrderKind.ENTRY,
                symbol = d.symbol,
                market = d.market,
                side = Side.BUY,
                quantity = quantity,
                limitPrice = limit,
                lastPrice = last,
                notionalKrw = limit.multiply(BigDecimal(quantity)).multiply(fx),
                snapshot = InputSnapshot(now, values),
            ),
        )
    }

    /**
     * 보호 손절은 매수마다 반드시 있다. 팀 손절가가 [entry] -minStopPct ~ -maxStopPct 밖이거나 없으면 -defaultStopPct다.
     * minStopPct가 2 이상이고(TeamRule) 아래로 맞추므로 손절가는 늘 [entry]보다 낮다.
     */
    fun protectiveStop(
        team: TeamRule,
        market: Market,
        proposed: BigDecimal?,
        entry: BigDecimal,
    ): Pair<BigDecimal, String> {
        fun below(pct: BigDecimal) = entry.multiply(BigDecimal.ONE.subtract(pct.divide(HUNDRED, MathContext.DECIMAL64)))
        val lowest = below(team.maxStopPct)
        val highest = below(team.minStopPct)
        if (proposed != null && proposed >= lowest && proposed <= highest) {
            val rounded = proposed.roundTo(market, RoundingMode.DOWN)
            if (rounded >= lowest) return rounded to "team"
        }
        return below(team.defaultStopPct).roundTo(market, RoundingMode.DOWN) to "default"
    }

    /**
     * 체결 뒤 평균 체결가 [avgCost]로 보호 손절을 다시 정한다. 주문 시점의 마지막 가격과 체결가가 달라도 -minStopPct ~ -maxStopPct 안에 든다.
     * 범위 값이 없거나 깨진 기록이면 ADR-0037의 기본 범위([TeamRule] 기본값)를 쓴다.
     */
    fun protectiveStopAtFill(
        values: Map<String, String>,
        market: Market,
        avgCost: BigDecimal,
    ): BigDecimal {
        fun decimal(key: String) = values[key]?.let { runCatching { BigDecimal(it) }.getOrNull() }
        val min = decimal(PlanKeys.TEAM_MIN_STOP_PCT)
        val max = decimal(PlanKeys.TEAM_MAX_STOP_PCT)
        val default = decimal(PlanKeys.TEAM_DEFAULT_STOP_PCT)
        val fence =
            if (min != null && max != null && default != null) {
                runCatching { TeamRule(defaultStopPct = default, minStopPct = min, maxStopPct = max) }.getOrNull()
            } else {
                null
            }
        return protectiveStop(fence ?: TeamRule(), market, decimal(PlanKeys.TEAM_STOP_PRICE), avgCost).first
    }

    private fun sell(
        limits: TradingLimits,
        d: TeamDecisionInput,
        portfolio: Portfolio,
        position: Position?,
        marketOpen: Boolean,
        snapshot: SymbolSnapshot?,
        ruleSetVersion: String,
        now: Instant,
    ): TeamFenceOutcome {
        if (position == null) return TeamFenceOutcome.Rejected(Rejection.TEAM_SELL_NOT_HELD)
        if (portfolio.hasOpenSell(d.market, d.symbol)) return TeamFenceOutcome.Rejected(Rejection.ALREADY_HELD_OR_OPEN)
        if (!marketOpen) return TeamFenceOutcome.Rejected(Rejection.MARKET_CLOSED)
        if (snapshot == null || snapshot.lastPrice.signum() <= 0) return TeamFenceOutcome.Rejected(Rejection.NO_QUOTE)
        val last = snapshot.lastPrice
        return TeamFenceOutcome.Submit(
            OrderIntent(
                book = PaperBook.TEAM,
                ruleId = SELL,
                kind = OrderKind.EXIT,
                symbol = position.symbol,
                market = position.market,
                side = Side.SELL,
                quantity = position.quantity,
                limitPrice = sellLimit(limits, position.market, last),
                lastPrice = last,
                notionalKrw = null,
                snapshot =
                    InputSnapshot(
                        now,
                        sortedMapOf(
                            PlanKeys.TEAM_DECISION_ID to d.decisionId,
                            PlanKeys.TEAM_MEETING_ID to d.meetingId,
                            PlanKeys.TEAM_DECISION_SEQ to d.seq.toString(),
                            "avgCost" to position.avgCost.toPlainString(),
                            "lastPrice" to last.toPlainString(),
                            "decidedAt" to d.decidedAt.toString(),
                            "validUntil" to d.validUntil.toString(),
                            "ruleSetVersion" to ruleSetVersion,
                        ),
                    ),
            ),
        )
    }

    /** 위로 맞춰서 가격 범위 검사를 반올림으로 넘지 않게 한다. */
    private fun sellLimit(
        limits: TradingLimits,
        market: Market,
        last: BigDecimal,
    ): BigDecimal =
        last
            .multiply(BigDecimal.ONE.subtract(limits.priceBandPct.divide(HUNDRED, MathContext.DECIMAL64)))
            .roundTo(market, RoundingMode.UP)
}
