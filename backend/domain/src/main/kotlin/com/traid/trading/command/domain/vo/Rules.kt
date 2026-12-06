package com.traid.trading.command.domain.vo

import com.traid.common.ChartLevels
import com.traid.common.Market
import com.traid.trading.command.domain.service.RuleSetValidatorService
import java.math.BigDecimal
import java.time.Duration

/** 매매 대상 범위(ADR-0018 보강 5). 어느 쪽이든 보유 종목의 청산과 보호 주문은 범위와 무관하다. */
enum class TradingScope { INDEX_MEMBERS, WATCHLIST }

/** 퍼센트 값은 퍼센트 단위다(-5 = -5%). 기록에 남은 version의 내용은 바꾸지 않는다. 규칙을 바꾸면 새 version을 쓴다. */
data class RuleSet(
    val version: String,
    /** 이 모델의 판정만 매매 입력으로 쓴다. */
    val primaryModel: String,
    val scope: TradingScope = TradingScope.INDEX_MEMBERS,
    /** 판정과 시세가 이보다 오래되면 그것에 기대는 규칙은 발동하지 않는다. 진입 주문 유효 시간도 이 값이다. */
    val staleness: Duration = Duration.ofMinutes(30),
    val indicatorStaleness: Duration = Duration.ofHours(18),
    val entry: EntryRule = EntryRule(),
    val exit: ExitRules = ExitRules(),
    val sizing: SizingOptions = SizingOptions(),
    val pricing: PricingOptions = PricingOptions(),
    val costs: CostAssumptions = CostAssumptions(),
    val selection: SelectionOptions = SelectionOptions(),
    /** 진입 경로 B: 돌파 매수(ADR-0020). 기본은 꺼짐. */
    val breakout: BreakoutRule = BreakoutRule(),
    /** 지지선 손절·추적 손절·저항선 목표의 값(ADR-0020). */
    val levelExits: LevelExitRules = LevelExitRules(),
    /** 진입 경로 C: 매매 의견(ADR-0021). 기본은 꺼짐. */
    val opinion: OpinionRule = OpinionRule(),
    /** 분위기 관문(ADR-0021). 신규 매수만 막거나 줄인다. 기본은 꺼짐. */
    val moodGate: MoodGate = MoodGate(),
    /** 백테스트 전용. 판정 없이 가격만으로 진입한다. 운영 엔진은 켜지 않는다. */
    val priceOnly: Boolean = false,
    /** 반등 경로(ADR-0024 2절). 백테스트 전용이고, 규칙 파일에서 켜면 엔진이 시작하지 않는다([RuleSetValidatorService.problems]). */
    val rebound: ReboundRule = ReboundRule(),
    /** 눌림목 경로(ADR-0033, 설계 3.1). ADR-0035 2단계부터 모의 엔진에서 켤 수 있다. */
    val pullback: PullbackRule = PullbackRule(),
    /** 시장 추세 관문(ADR-0033, 설계 4절). ADR-0035 2단계부터 모의 엔진에서 켤 수 있다. */
    val marketTrendGate: MarketTrendGate = MarketTrendGate(),
    /** 뉴스 관문(ADR-0033, 0035 3단계). 기본은 꺼짐이고, 꺼져 있으면 옛 동작과 같다. */
    val entryNewsGate: EntryNewsGate = EntryNewsGate(),
    /** TEAM 장부의 울타리(ADR-0037 6절). 기본은 꺼짐이고, 꺼져 있으면 엔진은 팀 결정을 읽지 않는다. */
    val team: TeamRule = TeamRule(),
) {
    init {
        require(version.isNotBlank()) { "version" }
        require(primaryModel.isNotBlank()) { "primaryModel" }
        require(!staleness.isNegative && !staleness.isZero) { "staleness" }
        require(!indicatorStaleness.isNegative && !indicatorStaleness.isZero) { "indicatorStaleness" }
        // 진입마다 손절 보호 주문을 짝으로 만들므로 손절은 필수다.
        require(exit.stopLossPct.signum() < 0) { "exit.stopLossPct must be negative (protective stop is mandatory)" }
    }

    val judgmentPlansLevels: Boolean get() = entry.exitPolicy == ExitPolicy.LEVEL

    val judgmentNeedsCandles: Boolean get() = judgmentPlansLevels || entry.chartFilter.enabled

    val opinionNeedsCandles: Boolean get() = opinion.enabled && opinion.exitPolicy == ExitPolicy.LEVEL

    val usesLevelExits: Boolean
        get() =
            entry.exitPolicy == ExitPolicy.LEVEL ||
                breakout.exitPolicy == ExitPolicy.LEVEL ||
                (opinion.enabled && opinion.exitPolicy == ExitPolicy.LEVEL) ||
                (rebound.enabled && rebound.exitPolicy == ExitPolicy.LEVEL) ||
                (pullback.enabled && pullback.exitPolicy == ExitPolicy.LEVEL)

    fun withExitPolicyForAllPaths(policy: ExitPolicy): RuleSet =
        copy(
            entry = entry.copy(exitPolicy = policy),
            breakout = breakout.copy(exitPolicy = policy),
            opinion = opinion.copy(exitPolicy = policy),
            rebound = rebound.copy(exitPolicy = policy),
            pullback = pullback.copy(exitPolicy = policy),
        )
}

/** 진입 경로 A: 주 판정자의 호재 판정. */
data class EntryRule(
    val enabled: Boolean = true,
    val id: String = "entry.judgment_sma",
    val minProbability: BigDecimal = BigDecimal("0.8"),
    val smaDays: Int = 20,
    /** 판정 경로의 기본은 고정 손절·익절이다(ADR-0020). */
    val exitPolicy: ExitPolicy = ExitPolicy.FIXED,
    /** 차트 거름망(ADR-0024 1절). 기본은 꺼짐. */
    val chartFilter: ChartFilterRule = ChartFilterRule(),
) {
    init {
        require(smaDays >= 1) { "smaDays" }
        require(minProbability.signum() > 0 && minProbability <= BigDecimal.ONE) { "minProbability" }
    }
}

/** 판정 경로(A)의 차트 거름망(ADR-0024 1절). 사는 것을 줄이기만 하고 청산·수량·한도·비상 정지는 건드리지 않는다. */
data class ChartFilterRule(
    val enabled: Boolean = false,
    val minRoomAtr: BigDecimal = BigDecimal("1.0"),
    val rejectBelowFallingTrendline: Boolean = true,
) {
    init {
        require(minRoomAtr.signum() >= 0 && minRoomAtr <= BigDecimal(MAX_ROOM_ATR)) {
            "entry.chartFilter.minRoomAtr must be in 0..$MAX_ROOM_ATR"
        }
    }

    companion object {
        const val MAX_ROOM_ATR = 10
    }
}

/** null이면 그 규칙은 끈다. 손절은 끌 수 없다. */
data class ExitRules(
    val stopLossPct: BigDecimal = BigDecimal("-5"),
    val takeProfitPct: BigDecimal? = BigDecimal("10"),
    val negativeJudgmentMinProbability: BigDecimal? = BigDecimal("0.8"),
    val maxHoldingTradingDays: Int? = 5,
    /** exit.opinion_sell(ADR-0032). 켜면 opinion.model이 있어야 하므로 코드 기본은 꺼짐이고 규칙 파일에서 켠다. */
    val opinionSellMinProbability: BigDecimal? = null,
) {
    init {
        require(takeProfitPct == null || takeProfitPct.signum() > 0) { "takeProfitPct" }
        require(maxHoldingTradingDays == null || maxHoldingTradingDays >= 1) { "maxHoldingTradingDays" }
    }
}

/** 진입 경로 B: 돌파 매수(ADR-0020). 가격만 쓴다. */
data class BreakoutRule(
    val enabled: Boolean = false,
    val id: String = "entry.breakout",
    val minTouches: Int = 2,
    val breakoutAtr: BigDecimal = BigDecimal("0.2"),
    val minVolumeRatio: BigDecimal = BigDecimal("1.5"),
    val smaDays: Int = 20,
    val minRewardRisk: BigDecimal = BigDecimal("1.5"),
    val maxHoldingTradingDays: Int = 10,
    val lookbackBars: Int = 90,
    /** 토스 호출 제한 때문에 두는 상한이다. */
    val scanMaxPerMarket: Int = 30,
    /** 청산과 보호 주문이 훑기를 기다리지 않게 나눠서 받는다. */
    val scanBatchPerCycle: Int = 10,
    /** 지지선 청산은 이 경로에만 쓰는 것이 운영 기본이다(ADR-0020). */
    val exitPolicy: ExitPolicy = ExitPolicy.FIXED,
) {
    init {
        require(id.isNotBlank()) { "breakout.id" }
        require(minTouches in 1..MAX_TOUCHES) { "breakout.minTouches must be in 1..$MAX_TOUCHES" }
        require(breakoutAtr.signum() >= 0 && breakoutAtr <= BigDecimal(3)) { "breakout.breakoutAtr must be in 0..3" }
        require(minVolumeRatio >= BigDecimal.ONE && minVolumeRatio <= BigDecimal(20)) { "breakout.minVolumeRatio must be in 1..20" }
        require(smaDays in 2..200) { "breakout.smaDays must be in 2..200" }
        require(minRewardRisk.signum() > 0 && minRewardRisk <= BigDecimal(20)) { "breakout.minRewardRisk must be in (0, 20]" }
        require(maxHoldingTradingDays in 1..60) { "breakout.maxHoldingTradingDays must be in 1..60" }
        require(lookbackBars in MIN_LOOKBACK..200) { "breakout.lookbackBars must be in $MIN_LOOKBACK..200" }
        require(
            lookbackBars >= smaDays + ChartLevels.ATR_PERIOD,
        ) { "breakout.lookbackBars must be at least smaDays + ${ChartLevels.ATR_PERIOD}" }
        require(scanMaxPerMarket in 1..MAX_SCAN) { "breakout.scanMaxPerMarket must be in 1..$MAX_SCAN" }
        require(scanBatchPerCycle in 1..MAX_SCAN) { "breakout.scanBatchPerCycle must be in 1..$MAX_SCAN" }
    }

    companion object {
        const val MAX_TOUCHES = 10
        const val MIN_LOOKBACK = 40
        const val MAX_SCAN = 100
    }
}

/** 하락 뒤 반등 경로(ADR-0024 2절, 백테스트 전용). 숫자는 제안값이고 데이터에 맞춰 고르지 않는다. 운영 엔진은 이 경로로 주문을 내지 않는다. */
data class ReboundRule(
    val enabled: Boolean = false,
    val id: String = "entry.rebound",
    val lookbackBars: Int = 60,
    val minDrawdownAtr: BigDecimal = BigDecimal("4.0"),
    val minBounceAtr: BigDecimal = BigDecimal("1.0"),
    val smaDays: Int = 5,
    val maxHoldingTradingDays: Int = 10,
    val exitPolicy: ExitPolicy = ExitPolicy.LEVEL,
) {
    init {
        require(id.isNotBlank()) { "rebound.id" }
        require(lookbackBars in MIN_LOOKBACK..MAX_LOOKBACK) { "rebound.lookbackBars must be in $MIN_LOOKBACK..$MAX_LOOKBACK" }
        require(minDrawdownAtr.signum() > 0 && minDrawdownAtr <= BigDecimal(20)) { "rebound.minDrawdownAtr must be in (0, 20]" }
        require(minBounceAtr.signum() >= 0 && minBounceAtr <= BigDecimal(10)) { "rebound.minBounceAtr must be in 0..10" }
        require(smaDays in 2..60) { "rebound.smaDays must be in 2..60" }
        require(smaDays <= lookbackBars) { "rebound.smaDays must not exceed rebound.lookbackBars" }
        require(maxHoldingTradingDays in 1..60) { "rebound.maxHoldingTradingDays must be in 1..60" }
    }

    companion object {
        const val MIN_LOOKBACK = 30
        const val MAX_LOOKBACK = 200
    }
}

/**
 * 눌림목 경로(ADR-0033, 설계 3.1). 숫자는 설계의 제안값이고 결과를 보고 바꾸지 않는다.
 * 손익비 하한과 최대 보유는 돌파 경로와 같은 값을 쓴다(설계 3절 표, 5.1).
 */
data class PullbackRule(
    val enabled: Boolean = false,
    val id: String = "entry.pullback",
    val lookbackBars: Int = 90,
    val trendSmaDays: Int = 60,
    val pullbackSmaDays: Int = 20,
    val resumeSmaDays: Int = 5,
    val highLookbackBars: Int = 20,
    val minPullbackAtr: BigDecimal = BigDecimal("2.0"),
    val touchLookbackBars: Int = 5,
    val touchAtr: BigDecimal = BigDecimal("0.5"),
    val minRewardRisk: BigDecimal = BigDecimal("1.5"),
    val maxHoldingTradingDays: Int = 10,
    val exitPolicy: ExitPolicy = ExitPolicy.LEVEL,
) {
    init {
        require(id.isNotBlank()) { "pullback.id" }
        require(trendSmaDays in 2..200) { "pullback.trendSmaDays must be in 2..200" }
        require(pullbackSmaDays in 2 until trendSmaDays) { "pullback.pullbackSmaDays must be in 2..trendSmaDays-1" }
        require(resumeSmaDays in 2 until pullbackSmaDays) { "pullback.resumeSmaDays must be in 2..pullbackSmaDays-1" }
        require(highLookbackBars in 2..60) { "pullback.highLookbackBars must be in 2..60" }
        require(touchLookbackBars in 1..highLookbackBars) { "pullback.touchLookbackBars must be in 1..highLookbackBars" }
        require(minPullbackAtr.signum() > 0 && minPullbackAtr <= BigDecimal(20)) { "pullback.minPullbackAtr must be in (0, 20]" }
        require(touchAtr.signum() >= 0 && touchAtr <= BigDecimal(5)) { "pullback.touchAtr must be in 0..5" }
        require(minRewardRisk.signum() > 0 && minRewardRisk <= BigDecimal(20)) { "pullback.minRewardRisk must be in (0, 20]" }
        require(maxHoldingTradingDays in 1..60) { "pullback.maxHoldingTradingDays must be in 1..60" }
        require(lookbackBars <= MAX_LOOKBACK) { "pullback.lookbackBars must be at most $MAX_LOOKBACK" }
        require(lookbackBars >= minBars) { "pullback.lookbackBars must be at least trendSmaDays + highLookbackBars" }
    }

    /** 눌린 구간의 가장 오래된 봉에서도 긴 이동평균을 낼 수 있어야 한다. */
    val minBars: Int get() = maxOf(trendSmaDays + highLookbackBars, ChartLevels.ATR_PERIOD + 2 * ChartLevels.DAILY_SWING + 1)

    companion object {
        const val MAX_LOOKBACK = 200
    }
}

/** 시장 추세 관문(설계 4절). 그 시장 지수의 마지막 완결 종가가 [smaDays]일 이동평균 위일 때만 신규 매수한다. 청산과 보호 주문은 보지 않는다. */
data class MarketTrendGate(
    val enabled: Boolean = false,
    val smaDays: Int = 60,
) {
    init {
        // 엔진은 토스 일봉 한 번(200개)에 완결 봉 여유 3개를 더해 받는다(TossIndexCloses).
        require(smaDays in 2..MAX_SMA_DAYS) { "marketTrendGate.smaDays must be in 2..$MAX_SMA_DAYS" }
    }

    companion object {
        const val MAX_SMA_DAYS = 197
    }
}

/**
 * 뉴스 관문(ADR-0033, 0035 3단계, 설계 4절). 그 종목에 [windowHours]시간 안의 주 판정자 악재 판정이나
 * 고정한 의견 모델·프롬프트(opinion.model, opinion.promptVersion)의 sell 의견이 기준 확률 이상이면 신규 매수만 막는다.
 * 숫자는 설계의 제안값이고, 바꾸려면 규칙 version을 올린다(ADR-0035).
 */
data class EntryNewsGate(
    val enabled: Boolean = false,
    val windowHours: Int = 24,
    val negativeJudgmentMinProbability: BigDecimal = BigDecimal("0.8"),
    val opinionSellMinProbability: BigDecimal = BigDecimal("0.8"),
) {
    init {
        require(windowHours in 1..MAX_WINDOW_HOURS) { "entryNewsGate.windowHours must be in 1..$MAX_WINDOW_HOURS" }
        require(negativeJudgmentMinProbability.signum() > 0 && negativeJudgmentMinProbability <= BigDecimal.ONE) {
            "entryNewsGate.negativeJudgmentMinProbability must be in (0, 1]"
        }
        require(opinionSellMinProbability.signum() > 0 && opinionSellMinProbability <= BigDecimal.ONE) {
            "entryNewsGate.opinionSellMinProbability must be in (0, 1]"
        }
    }

    val window: Duration get() = Duration.ofHours(windowHours.toLong())

    companion object {
        const val MAX_WINDOW_HOURS = 168
    }
}

/**
 * TEAM 장부의 울타리(ADR-0037 6절). 무엇을 사고팔지는 팀이 정하고 이 값은 엔진이 강제한다.
 * 한도 숫자는 RULES와 같은 limits를 쓰고 장부마다 따로 센다. 파일은 ADR의 범위(손절 -2%~-10%, 최대 보유 20거래일)를 좁힐 수만 있다.
 */
data class TeamRule(
    val enabled: Boolean = false,
    /** 팀 손절가가 없거나 범위 밖이면 진입가에서 이만큼 아래에 보호 손절을 건다. */
    val defaultStopPct: BigDecimal = BigDecimal("5"),
    val minStopPct: BigDecimal = BigDecimal("2"),
    val maxStopPct: BigDecimal = BigDecimal("10"),
    /** 이 거래일이 지나면 판다. 팀이 다시 들겠다고 정하면 그 시점부터 이만큼 늘린다. */
    val maxHoldingTradingDays: Int = 20,
) {
    init {
        require(minStopPct >= BigDecimal(MIN_STOP_PCT)) { "team.minStopPct must be at least $MIN_STOP_PCT (ADR-0037)" }
        require(maxStopPct <= BigDecimal(MAX_STOP_PCT)) { "team.maxStopPct must be at most $MAX_STOP_PCT (ADR-0037)" }
        require(minStopPct < maxStopPct) { "team.minStopPct must be below team.maxStopPct" }
        require(defaultStopPct >= minStopPct && defaultStopPct <= maxStopPct) {
            "team.defaultStopPct must be between team.minStopPct and team.maxStopPct"
        }
        require(maxHoldingTradingDays in 1..MAX_HOLDING_DAYS) { "team.maxHoldingTradingDays must be in 1..$MAX_HOLDING_DAYS (ADR-0037)" }
    }

    companion object {
        const val MIN_STOP_PCT = 2
        const val MAX_STOP_PCT = 10
        const val MAX_HOLDING_DAYS = 20
    }
}

/** 진입 경로 C: 매매 의견(ADR-0021 10절). 의견은 종목만 고르고 주문은 규칙·한도·비상 정지가 정한다. promptVersion을 바꾸려면 규칙 version을 올린다. */
data class OpinionRule(
    val enabled: Boolean = false,
    val id: String = "entry.opinion",
    val model: String = "",
    val promptVersion: String = "opinion-v2",
    val minProbability: BigDecimal = BigDecimal("0.8"),
    val smaDays: Int = 20,
    val exitPolicy: ExitPolicy = ExitPolicy.FIXED,
) {
    init {
        require(smaDays in 1..200) { "opinion.smaDays must be in 1..200" }
    }
}

/** 분위기 관문(ADR-0021 10절). 신규 매수를 막거나 줄이기만 하고 늘리지 않는다. 청산과 보호 주문은 보지 않는다. */
data class MoodGate(
    val enabled: Boolean = false,
    val paths: List<String> = listOf("entry.opinion"),
    val promptVersion: String = "mood-v1",
    val neutralFactor: BigDecimal = BigDecimal("0.5"),
)

/** 새로 연 종목만 LEVEL이고, 이 변경 전의 종목은 늘 FIXED(고정 -5%·+10%)다. */
enum class ExitPolicy { FIXED, LEVEL }

/** 지지선 손절·추적 손절·저항선 목표의 값(ADR-0020). 추적 손절은 올리기만 한다. */
data class LevelExitRules(
    val stopAtr: BigDecimal = BigDecimal("0.5"),
    val minStopPct: BigDecimal = BigDecimal("2"),
    val maxStopPct: BigDecimal = BigDecimal("8"),
    val fallbackStopPct: BigDecimal = BigDecimal("5"),
    val fallbackTargetPct: BigDecimal = BigDecimal("10"),
    val trailStartAtr: BigDecimal = BigDecimal("1.0"),
    val trailAtr: BigDecimal = BigDecimal("2.0"),
    val riskBudgetKrw: BigDecimal = BigDecimal("15000"),
) {
    init {
        require(stopAtr.signum() >= 0 && stopAtr <= BigDecimal(3)) { "exits.stopAtr must be in 0..3" }
        require(minStopPct.signum() > 0) { "exits.minStopPct must be positive" }
        require(maxStopPct <= BigDecimal(30)) { "exits.maxStopPct must be at most 30" }
        require(minStopPct < maxStopPct) { "exits.minStopPct must be below exits.maxStopPct" }
        require(fallbackStopPct >= minStopPct && fallbackStopPct <= maxStopPct) {
            "exits.fallbackStopPct must be between minStopPct and maxStopPct"
        }
        require(fallbackTargetPct.signum() > 0 && fallbackTargetPct <= BigDecimal(100)) { "exits.fallbackTargetPct must be in (0, 100]" }
        require(trailStartAtr.signum() > 0 && trailStartAtr <= BigDecimal(10)) { "exits.trailStartAtr must be in (0, 10]" }
        require(trailAtr.signum() > 0 && trailAtr <= BigDecimal(10)) { "exits.trailAtr must be in (0, 10]" }
        require(riskBudgetKrw.signum() > 0) { "exits.riskBudgetKrw must be positive" }
    }
}

data class SizingOptions(
    val targetAmountKrw: BigDecimal = BigDecimal("300000"),
    val nasdaqHalving: NasdaqHalving = NasdaqHalving(),
) {
    init {
        require(targetAmountKrw.signum() > 0) { "targetAmountKrw" }
    }
}

data class NasdaqHalving(
    val enabled: Boolean = false,
    val thresholdPct: BigDecimal = BigDecimal("-1"),
    val factor: BigDecimal = BigDecimal("0.5"),
)

data class PricingOptions(
    val buyOffsetPct: BigDecimal = BigDecimal.ZERO,
    val sellOffsetPct: BigDecimal = BigDecimal("0.5"),
)

/** 비용 가정(ADR-0016). 왕복 퍼센트이며 체결마다 절반씩 반영한다. */
data class CostAssumptions(
    val roundTripKrPct: BigDecimal = BigDecimal("0.3"),
    val roundTripUsPct: BigDecimal = BigDecimal("0.5"),
) {
    fun roundTripPct(market: Market): BigDecimal =
        when (market) {
            Market.KR -> roundTripKrPct
            Market.US -> roundTripUsPct
        }

    fun perSidePct(market: Market): BigDecimal = roundTripPct(market).divide(BigDecimal(2))
}
