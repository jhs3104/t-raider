package com.traid.trading.command.domain.service

import com.traid.common.ChartLevels
import com.traid.common.LevelKind
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.TrendDirection
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.BreakoutKind
import com.traid.trading.command.domain.vo.BreakoutResult
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.LevelExitRules
import com.traid.trading.command.domain.vo.LevelPlan
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.PullbackRule
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.TradingLimits
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** 돌파 신호 탐지(ADR-0020). 완결된 일봉만 받는다. 진행 중인 봉은 넘기지 않는다. */
object BreakoutDetectorService {
    fun detect(
        rule: BreakoutRule,
        exits: LevelExitRules,
        symbol: Symbol,
        market: Market,
        name: String,
        candles: List<DailyCandle>,
    ): BreakoutResult {
        val minBars = maxOf(rule.smaDays, ChartLevels.VOLUME_PERIOD + 1, ChartLevels.ATR_PERIOD + 2 * ChartLevels.DAILY_SWING + 1)
        if (candles.size < minBars) return BreakoutResult.Rejected(Rejection.SHORT_HISTORY)
        val bars = candles.map { it.toBar() }
        val last = bars.last()
        val full = ChartLevels.compute(bars, ChartLevels.DAILY_SWING)
        val summary = full.summary ?: return BreakoutResult.Rejected(Rejection.SHORT_HISTORY)
        val atr = summary.atr ?: return BreakoutResult.Rejected(Rejection.SHORT_HISTORY)
        if (atr <= 0.0) return BreakoutResult.Rejected(Rejection.SHORT_HISTORY)

        // 마지막 봉이 선을 넘으면 그 선은 지지선이 되므로 저항선은 마지막 봉을 빼고 계산한다.
        val prior = ChartLevels.compute(bars.dropLast(1), ChartLevels.DAILY_SWING)
        val resistance =
            prior.levels
                .filter { it.kind == LevelKind.RESISTANCE && it.touches >= rule.minTouches }
                .minByOrNull { it.price }
        val margin = rule.breakoutAtr.toDouble() * atr
        val byLevel = resistance != null && last.close > resistance.price + margin

        val line = full.trendLines.firstOrNull { it.direction == TrendDirection.FALLING && it.broken }
        val alreadyBroken = prior.trendLines.any { it.direction == TrendDirection.FALLING && it.broken }
        val byLine = line != null && !alreadyBroken

        if (!byLevel && !byLine) return BreakoutResult.Rejected(Rejection.NO_BREAKOUT)
        val ratio = summary.volumeRatio
        if (ratio == null || ratio < rule.minVolumeRatio.toDouble()) return BreakoutResult.Rejected(Rejection.LOW_VOLUME)
        val sma = bars.takeLast(rule.smaDays).map { it.close }.average()
        if (last.close <= sma) return BreakoutResult.Rejected(Rejection.NOT_ABOVE_SMA)

        val kind = if (byLevel) BreakoutKind.RESISTANCE else BreakoutKind.TRENDLINE
        val hit =
            BreakoutHit(
                symbol = symbol,
                market = market,
                name = name,
                barDate = candles.last().date,
                kind = kind,
                levelPrice = resistance?.takeIf { byLevel }?.price ?: line!!.last.price,
                touches = resistance?.takeIf { byLevel }?.touches ?: 2,
                close = last.close,
                atr = atr,
                volumeRatio = ratio,
                sma = sma,
                levels = full.levels.map { it.price },
            )
        val plan = LevelPlannerService.plan(exits, market, BigDecimal.valueOf(hit.close), hit.atr, hit.levels)
        if (!LevelPlannerService.hasRoom(plan, rule)) return BreakoutResult.Rejected(Rejection.NO_ROOM)
        return BreakoutResult.Hit(hit)
    }
}

/** 지지선 손절과 저항선 목표(ADR-0020 3절). */
object LevelPlannerService {
    private val HUNDRED = BigDecimal(100)

    fun plan(
        exits: LevelExitRules,
        market: Market,
        entry: BigDecimal,
        atr: Double,
        levels: List<Double>,
    ): LevelPlan {
        val prices = levels.map { BigDecimal.valueOf(it) }
        val support = prices.filter { it < entry }.maxOrNull()
        val resistance = prices.filter { it > entry }.minOrNull()
        val buffer = exits.stopAtr.multiply(BigDecimal.valueOf(atr))
        val raw =
            support?.subtract(buffer)
                ?: entry.multiply(BigDecimal.ONE.subtract(exits.fallbackStopPct.divide(HUNDRED, MathContext.DECIMAL64)))
        val lowest = entry.multiply(BigDecimal.ONE.subtract(exits.maxStopPct.divide(HUNDRED, MathContext.DECIMAL64)))
        val highest = entry.multiply(BigDecimal.ONE.subtract(exits.minStopPct.divide(HUNDRED, MathContext.DECIMAL64)))
        val stop = raw.max(lowest).min(highest).roundTo(market, RoundingMode.DOWN)
        val target =
            (resistance ?: entry.multiply(BigDecimal.ONE.add(exits.fallbackTargetPct.divide(HUNDRED, MathContext.DECIMAL64))))
                .roundTo(market, RoundingMode.DOWN)
        val risk = entry.subtract(stop)
        val rr = if (resistance != null && risk.signum() > 0) resistance.subtract(entry).divide(risk, MathContext.DECIMAL64) else null
        return LevelPlan(
            entry,
            stop,
            target,
            support?.roundTo(market, RoundingMode.HALF_UP),
            resistance?.roundTo(market, RoundingMode.HALF_UP),
            rr,
        )
    }

    fun hasRoom(
        plan: LevelPlan,
        rule: BreakoutRule,
    ): Boolean = plan.rewardRisk == null || plan.rewardRisk >= rule.minRewardRisk

    /** 주문 가격으로 다시 세운 돌파 계획. 손익비가 모자라면 null이다(Rejection.NO_ROOM). */
    fun breakoutPlan(
        exits: LevelExitRules,
        rule: BreakoutRule,
        hit: BreakoutHit,
        limit: BigDecimal,
    ): LevelPlan? = plan(exits, hit.market, limit, hit.atr, hit.levels).takeIf { hasRoom(it, rule) }

    /** 반등의 손절은 그 저점 아래다(ADR-0024). 주문 가격이 저점 이하면 null이다(Rejection.BELOW_REBOUND_LOW). */
    fun reboundPlan(
        exits: LevelExitRules,
        hit: ReboundHit,
        limit: BigDecimal,
    ): LevelPlan? {
        if (limit <= BigDecimal.valueOf(hit.swingLow)) return null
        val levels = hit.levels.filter { BigDecimal.valueOf(it) > limit } + hit.swingLow
        return plan(exits, hit.market, limit, hit.atr, levels)
    }

    /**
     * 눌림목의 손절은 눌린 동안의 최저가 아래, 목표는 위쪽 다음 저항선이다(설계 3.1).
     * 주문 가격이 그 최저가 이하면(Rejection.BELOW_PULLBACK_LOW) 또는 손익비가 모자라면(Rejection.NO_ROOM) null이다.
     */
    fun pullbackPlan(
        exits: LevelExitRules,
        rule: PullbackRule,
        hit: PullbackHit,
        limit: BigDecimal,
    ): LevelPlan? {
        if (limit <= BigDecimal.valueOf(hit.pullbackLow)) return null
        val levels = hit.levels.filter { BigDecimal.valueOf(it) > limit } + hit.pullbackLow
        return plan(exits, hit.market, limit, hit.atr, levels).takeIf { it.rewardRisk == null || it.rewardRisk >= rule.minRewardRisk }
    }

    /** 한도 검사는 이 수량에도 그대로 적용된다. 여기서는 상한만 맞춘다. */
    fun quantity(
        exits: LevelExitRules,
        limits: TradingLimits,
        plan: LevelPlan,
        fx: BigDecimal,
        factor: BigDecimal = BigDecimal.ONE,
    ): Int {
        val riskKrw = plan.riskPerShare.multiply(fx)
        val priceKrw = plan.entry.multiply(fx)
        if (riskKrw.signum() <= 0 || priceKrw.signum() <= 0) return 0
        val byLimit = limits.perSymbolMaxKrw.divide(priceKrw, 0, RoundingMode.DOWN)
        val byRisk = exits.riskBudgetKrw.divide(riskKrw, 0, RoundingMode.DOWN)
        return byLimit
            .min(byRisk)
            .multiply(factor)
            .setScale(0, RoundingMode.DOWN)
            .toInt()
    }

    fun planFromCandles(
        exits: LevelExitRules,
        market: Market,
        entry: BigDecimal,
        candles: List<DailyCandle>,
    ): Pair<LevelPlan, Double>? {
        if (candles.size < ChartLevels.ATR_PERIOD + 1) return null
        val result = ChartLevels.compute(candles.map { it.toBar() }, ChartLevels.DAILY_SWING)
        val atr = result.summary?.atr?.takeIf { it > 0.0 } ?: return null
        return plan(exits, market, entry, atr, result.levels.map { it.price }) to atr
    }
}

/** 추적 손절(ADR-0020 3절). 손절은 올라가기만 한다. */
object TrailingStopService {
    fun update(
        exits: LevelExitRules,
        position: Position,
        closes: List<DailyClose>,
    ): Position? {
        if (position.exitPolicy != ExitPolicy.LEVEL) return null
        val atr = position.entryAtr ?: return null
        val stop = position.stopPrice ?: return null
        val entryDate = position.openedOn()
        val since = closes.filter { !it.date.isBefore(entryDate) }
        if (since.isEmpty()) return null
        val previousHigh = position.highestClose ?: position.avgCost
        val high = since.maxOf { it.close }.max(previousHigh)
        val start = position.avgCost.add(exits.trailStartAtr.multiply(atr))
        val trailing = position.trailing || high >= start
        var nextStop = stop
        if (trailing) {
            val candidate = high.subtract(exits.trailAtr.multiply(atr)).roundTo(position.market, RoundingMode.DOWN)
            if (candidate > nextStop) nextStop = candidate
        }
        if (high.compareTo(previousHigh) == 0 && trailing == position.trailing && nextStop.compareTo(stop) == 0) return null
        return position.copy(highestClose = high, trailing = trailing, stopPrice = nextStop)
    }
}
