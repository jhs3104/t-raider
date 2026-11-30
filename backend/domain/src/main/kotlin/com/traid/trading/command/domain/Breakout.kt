package com.traid.trading.command.domain

import com.traid.common.Bar
import com.traid.common.ChartLevels
import com.traid.common.LevelKind
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.TrendDirection
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneOffset

/** 완결된 일봉 하나. 날짜는 그 시장의 현지 거래일이다. */
data class DailyCandle(
    val date: LocalDate,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
) {
    /** 공유 커널의 계산용 봉. 시각은 날짜의 자정(UTC)으로 고정한다(날짜 순서만 쓰인다). */
    fun toBar(): Bar =
        Bar(
            date.atStartOfDay().toInstant(ZoneOffset.UTC),
            open.toDouble(),
            high.toDouble(),
            low.toDouble(),
            close.toDouble(),
            volume.toDouble(),
        )
}

enum class BreakoutKind { RESISTANCE, TRENDLINE }

/**
 * 돌파 신호 하나: 한 종목의 마지막 완결된 일봉([barDate])에서 낸 것. 가격만으로 정한다(AI 판단이 아니다).
 * 주문을 낼 때는 이 값이 아니라 그때의 가격으로 손절과 목표를 다시 계획하고, 계획에 쓸 선은 [levels]에서 가져온다.
 */
data class BreakoutHit(
    val symbol: Symbol,
    val market: Market,
    val name: String,
    val barDate: LocalDate,
    val kind: BreakoutKind,
    /** 넘은 저항선의 가격. 추세선이면 마지막 봉 자리까지 늘린 가격이다. */
    val levelPrice: Double,
    /** 저항선이 닿은 횟수. 추세선이면 선을 이은 고점 수(2)다. */
    val touches: Int,
    /** 신호를 낸 일봉의 종가. */
    val close: Double,
    val atr: Double,
    /** 신호 일봉의 거래량 / 최근 20봉 평균. */
    val volumeRatio: Double,
    val sma: Double,
    /** 신호 일봉까지 계산한 지지·저항선 가격(전부). 손절과 목표를 정하는 데 쓴다. */
    val levels: List<Double>,
) {
    /** 같은 신호로 다시 사지 않게 주문에 남기는 ID. */
    val id: String get() = "breakout:${symbol.value}:$barDate"
}

sealed interface BreakoutResult {
    data class Hit(
        val hit: BreakoutHit,
    ) : BreakoutResult

    data class Rejected(
        val reason: String,
    ) : BreakoutResult
}

/**
 * 돌파 신호 탐지 (ADR-0020). 입력은 완결된 일봉(오래된 것부터)뿐이고 마지막 봉이 신호를 보는 봉이다. 진행 중인 봉은 넘기지 않는다.
 * - 저항선은 마지막 봉을 뺀 봉으로 계산한다. 마지막 봉이 선을 넘는 순간 선은 지지선으로 바뀌기 때문이다.
 * - 종가가 가장 가까운 저항선(닿은 횟수 minTouches 이상)을 breakoutAtr x ATR 넘게 넘었거나, 내려오는 추세선을 막 이탈했다.
 * - 거래량 비율은 [ChartLevels]의 정의(마지막 봉을 포함한 20봉 평균 대비)를 그대로 쓴다.
 */
object BreakoutDetector {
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

        // 저항선 돌파: 마지막 봉 전까지 계산한 저항선 가운데 가장 가까운 것.
        val prior = ChartLevels.compute(bars.dropLast(1), ChartLevels.DAILY_SWING)
        val resistance =
            prior.levels
                .filter { it.kind == LevelKind.RESISTANCE && it.touches >= rule.minTouches }
                .minByOrNull { it.price }
        val margin = rule.breakoutAtr.toDouble() * atr
        val byLevel = resistance != null && last.close > resistance.price + margin

        // 추세선 이탈: 내려오는 고점선이 이 봉에서 막 깨졌다(앞 봉에서는 아직 아니었다).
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
        // 손절을 정한 뒤 위로 남은 자리가 충분한지 본다. 신호 일봉의 종가를 진입가로 본다(주문 때는 그때의 가격으로 다시 본다).
        val plan = LevelPlanner.plan(exits, market, BigDecimal.valueOf(hit.close), hit.atr, hit.levels)
        if (!LevelPlanner.hasRoom(plan, rule)) return BreakoutResult.Rejected(Rejection.NO_ROOM)
        return BreakoutResult.Hit(hit)
    }
}

/** 진입가에서 정한 손절과 목표. [supportUsed], [resistanceUsed]는 선에서 왔을 때만 값이 있다(없으면 고정 비율을 썼다). */
data class LevelPlan(
    val entry: BigDecimal,
    val stop: BigDecimal,
    val target: BigDecimal,
    val supportUsed: BigDecimal?,
    val resistanceUsed: BigDecimal?,
    /** (목표 - 진입가) / (진입가 - 손절). 목표가 저항선에서 왔을 때만 값이 있다. */
    val rewardRisk: BigDecimal?,
) {
    val riskPerShare: BigDecimal get() = entry.subtract(stop)
}

/**
 * 지지선 손절과 저항선 목표 (ADR-0020 3절). 순수 함수다.
 * 손절 = 진입가 아래 가장 가까운 지지선 - stopAtr x ATR을 진입가 -minStopPct ~ -maxStopPct% 안으로 맞춘 값(지지선이 없으면 -fallbackStopPct%).
 * 목표 = 진입가 위 가장 가까운 저항선(없으면 +fallbackTargetPct%). 선은 진입가를 기준으로 가른다: 가격이 선을 넘으면 그 선은 지지선이다.
 */
object LevelPlanner {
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

    /** 위로 남은 자리가 충분한가: 저항선이 없으면 통과, 있으면 손익비가 [BreakoutRule.minRewardRisk] 이상이어야 한다. */
    fun hasRoom(
        plan: LevelPlan,
        rule: BreakoutRule,
    ): Boolean = plan.rewardRisk == null || plan.rewardRisk >= rule.minRewardRisk

    /**
     * 수량 = min(종목당 한도로 살 수 있는 수량, 위험 예산 / (진입가 - 손절)) x [factor], 내림. 금액은 원화로 맞춘다.
     * 한도 검사는 이 수량에도 그대로 적용된다(여기서는 상한만 맞춘다).
     */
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

    /** 일봉으로 계획한다. ATR을 낼 수 없으면(봉이 모자라면) null이다. */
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

/** 추적 손절 (ADR-0020 3절). 순수 함수이고 손절은 올라가기만 한다. */
object TrailingStop {
    /**
     * [position]이 LEVEL 정책이면 완결된 일봉 종가([closes])로 최고 종가, 추적 시작, 손절을 새로 계산해 돌려준다. 바뀐 것이 없으면 null이다.
     * 종가가 진입가 + trailStartAtr x ATR 이상이 되면 추적이 시작되고(되돌려지지 않는다), 손절 = max(현재 손절, 진입 이후 최고 종가 - trailAtr x ATR)이다.
     */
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

/** 진입 주문의 입력 스냅샷에 남기는 계획 값의 이름. 체결로 보유 종목이 생길 때 이 값에서 정책을 옮긴다(규칙 평가기와 장부가 같은 이름을 쓴다). */
object PlanKeys {
    const val EXIT_POLICY = "exitPolicy"
    const val STOP_PRICE = "stopPrice"
    const val TARGET_PRICE = "targetPrice"
    const val ATR = "atr"
    const val MAX_HOLDING = "maxHoldingTradingDays"
    const val HIT_ID = "hitId"
    const val PATH = "path"

    /** 의견 경로(C)가 쓴 매매 의견의 메시지 ID. 같은 의견으로 다시 사지 않는 기준이다(ADR-0021). */
    const val OPINION_ID = "opinionMessageId"
}
