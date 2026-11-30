package com.traid.trading.command.domain

import com.traid.common.ChartLevels
import com.traid.common.Market
import java.math.BigDecimal
import java.time.Duration

/**
 * 매매 대상 범위 (ADR-0018 보강 5).
 * [INDEX_MEMBERS]: 엔진이 직접 고른다. 진입 후보는 지수 구성 종목(코스피200, S&P500) 가운데 진입 판정이 있는 종목이다.
 * [WATCHLIST]: 관심 종목만 쓴다(처음 규칙). 어느 쪽이든 보유 종목의 청산과 보호 주문은 범위와 무관하다.
 */
enum class TradingScope { INDEX_MEMBERS, WATCHLIST }

/**
 * 규칙 묶음. 평범한 값이라서 YAML과 1:1로 대응한다. 퍼센트 값은 퍼센트 단위다 (-5 = -5%).
 * 기록에 남긴 [version]의 내용은 바꾸지 않는다. 규칙을 바꾸면 새 version을 쓴다.
 */
data class RuleSet(
    val version: String,
    /** 주 판정자의 모델 ID. 이 모델의 판정만 매매 입력으로 쓴다. */
    val primaryModel: String,
    val scope: TradingScope = TradingScope.INDEX_MEMBERS,
    /** 판정과 시세가 이보다 오래되면 그것에 기대는 규칙은 발동하지 않는다. 진입 주문 유효 시간도 이 값이다. */
    val staleness: Duration = Duration.ofMinutes(30),
    /** 지표(나스닥 등락)용 기준 시간. 밤새 쌓인 값을 아침에 쓰므로 판정보다 길다. */
    val indicatorStaleness: Duration = Duration.ofHours(18),
    val entry: EntryRule = EntryRule(),
    val exit: ExitRules = ExitRules(),
    val sizing: SizingOptions = SizingOptions(),
    val pricing: PricingOptions = PricingOptions(),
    val costs: CostAssumptions = CostAssumptions(),
    val selection: SelectionOptions = SelectionOptions(),
    /** 진입 경로 B: 돌파 매수 (ADR-0020). 기본은 꺼짐이라서 이 절이 없는 옛 규칙 파일은 그대로 돈다. */
    val breakout: BreakoutRule = BreakoutRule(),
    /**
     * 지지선 손절·추적 손절·저항선 목표의 값 (ADR-0020). 어느 경로가 이 정책을 쓰는지는 경로마다 `exitPolicy`가 정한다
     * ([EntryRule.exitPolicy], [BreakoutRule.exitPolicy]). 쓰는 경로가 없으면 이 값은 쓰이지 않는다.
     */
    val levelExits: LevelExitRules = LevelExitRules(),
    /** 진입 경로 C: 매매 의견 (ADR-0021). 코드 기본값은 꺼짐이라서 이 절이 없는 옛 규칙 파일은 그대로 돈다. */
    val opinion: OpinionRule = OpinionRule(),
    /** 분위기 관문 (ADR-0021). 고른 진입 경로의 신규 매수만 막거나 줄인다. 코드 기본값은 꺼짐. */
    val moodGate: MoodGate = MoodGate(),
    /**
     * 가격만 쓰는 변형. 판정 조건을 보지 않고 매매 대상 중 마지막 종가가 이동평균 위인 종목을 진입 대상으로 삼는다(청산은 같다).
     * 과거 일봉만으로 백테스트할 때 쓴다. 운영 엔진은 이 값을 켜지 않는다.
     */
    val priceOnly: Boolean = false,
    /**
     * 하락 뒤 반등 경로 (ADR-0024 2절). 백테스트 전용이다: 운영 엔진의 순환은 이 경로를 읽지 않고, 규칙 파일에서 켜면 엔진은 시작하지 않는다
     * ([RuleSetValidator.problems]). 백테스트가 한 번의 실행에만 쓰는 사본에서 켠다.
     */
    val rebound: ReboundRule = ReboundRule(),
) {
    init {
        require(version.isNotBlank()) { "version" }
        require(primaryModel.isNotBlank()) { "primaryModel" }
        require(!staleness.isNegative && !staleness.isZero) { "staleness" }
        require(!indicatorStaleness.isNegative && !indicatorStaleness.isZero) { "indicatorStaleness" }
        // 진입마다 손절 보호 주문을 짝으로 만들므로 손절은 필수다.
        require(exit.stopLossPct.signum() < 0) { "exit.stopLossPct must be negative (protective stop is mandatory)" }
    }

    /** 판정 경로의 진입이 지지선 손절을 계획하는가(청산 정책이 LEVEL). */
    val judgmentPlansLevels: Boolean get() = entry.exitPolicy == ExitPolicy.LEVEL

    /**
     * 판정 경로의 후보에 일봉(시가·고가·저가·종가·거래량)이 필요한가: 지지선 손절을 계획하거나 차트 거름망(ADR-0024)이 켜졌을 때다.
     * 엔진 순환과 백테스트가 같은 규칙으로 본다.
     */
    val judgmentNeedsCandles: Boolean get() = judgmentPlansLevels || entry.chartFilter.enabled

    /** 의견 경로가 지지선 손절을 계획하려면 일봉이 필요한가. */
    val opinionNeedsCandles: Boolean get() = opinion.enabled && opinion.exitPolicy == ExitPolicy.LEVEL

    /** 어느 경로든 지지선 청산을 쓰면 true. 이때만 [levelExits]의 값이 쓰인다. */
    val usesLevelExits: Boolean
        get() =
            entry.exitPolicy == ExitPolicy.LEVEL ||
                breakout.exitPolicy == ExitPolicy.LEVEL ||
                (opinion.enabled && opinion.exitPolicy == ExitPolicy.LEVEL) ||
                (rebound.enabled && rebound.exitPolicy == ExitPolicy.LEVEL)

    /** 백테스트 변형: 모든 경로의 청산 정책을 한 가지로 덮어쓴 사본. */
    fun withExitPolicyForAllPaths(policy: ExitPolicy): RuleSet =
        copy(
            entry = entry.copy(exitPolicy = policy),
            breakout = breakout.copy(exitPolicy = policy),
            opinion = opinion.copy(exitPolicy = policy),
            rebound = rebound.copy(exitPolicy = policy),
        )
}

/**
 * 진입 경로 A: 주 판정자가 호재, 확률 [minProbability] 이상이고 마지막 종가가 [smaDays]일 이동평균 위.
 * [enabled]가 false면 이 경로는 후보도 주문도 내지 않는다(경로 B와 따로 끌 수 있다).
 */
data class EntryRule(
    val enabled: Boolean = true,
    val id: String = "entry.judgment_sma",
    val minProbability: BigDecimal = BigDecimal("0.8"),
    val smaDays: Int = 20,
    /** 이 경로로 연 보유 종목의 청산 정책. 판정 경로의 기본은 고정 손절·익절이다(ADR-0020). */
    val exitPolicy: ExitPolicy = ExitPolicy.FIXED,
    /** 차트 거름망 (ADR-0024 1절). 코드 기본값은 꺼짐이라서 이 절이 없는 규칙 파일은 그대로 돈다. */
    val chartFilter: ChartFilterRule = ChartFilterRule(),
) {
    init {
        require(smaDays >= 1) { "smaDays" }
        require(minProbability.signum() > 0 && minProbability <= BigDecimal.ONE) { "minProbability" }
    }
}

/**
 * 판정 경로(A)의 차트 거름망 (ADR-0024 1절). 후보가 호재·확률·이동평균 조건을 채운 뒤 마지막 완결 일봉까지의 선으로 두 가지를 더 본다.
 * - 지금 가격 위 가장 가까운 저항선까지가 [minRoomAtr] x ATR 이상 남아야 한다(위에 저항선이 없으면 통과).
 * - [rejectBelowFallingTrendline]이 켜져 있으면, 깨지지 않은 내려오는 추세선 아래에서는 사지 않는다.
 * 사는 것을 줄이기만 한다. 청산, 수량, 한도, 비상 정지, 주문 게이트는 보지 않는다. 돌파 경로(B)와 의견 경로(C)에는 걸지 않는다.
 */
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

/** 청산 규칙. null이면 그 규칙은 끈다. 손절은 끌 수 없다. */
data class ExitRules(
    val stopLossPct: BigDecimal = BigDecimal("-5"),
    val takeProfitPct: BigDecimal? = BigDecimal("10"),
    val negativeJudgmentMinProbability: BigDecimal? = BigDecimal("0.8"),
    val maxHoldingTradingDays: Int? = 5,
) {
    init {
        require(takeProfitPct == null || takeProfitPct.signum() > 0) { "takeProfitPct" }
        require(maxHoldingTradingDays == null || maxHoldingTradingDays >= 1) { "maxHoldingTradingDays" }
    }
}

/**
 * 진입 경로 B: 돌파 매수 (ADR-0020). 가격만 쓰므로 백테스트할 수 있다.
 * 신호는 그 시장의 마지막 완결된 일봉에서만 낸다: 종가가 저항선(닿은 횟수 [minTouches] 이상)을 [breakoutAtr] x ATR 넘게 넘었거나
 * 내려오는 추세선을 이탈했고, 거래량이 20봉 평균의 [minVolumeRatio]배 이상이며, 종가가 [smaDays]일 이동평균 위일 때다.
 * 손절을 정한 뒤 진입가 위 다음 저항선까지가 (진입가 - 손절)의 [minRewardRisk]배 이상 남아야 한다(저항선이 없으면 통과).
 */
data class BreakoutRule(
    val enabled: Boolean = false,
    val id: String = "entry.breakout",
    val minTouches: Int = 2,
    val breakoutAtr: BigDecimal = BigDecimal("0.2"),
    val minVolumeRatio: BigDecimal = BigDecimal("1.5"),
    val smaDays: Int = 20,
    val minRewardRisk: BigDecimal = BigDecimal("1.5"),
    /** 이 경로로 연 보유 종목의 최대 보유 거래일. 판정 경로는 `exit.maxHoldingTradingDays`를 쓴다. */
    val maxHoldingTradingDays: Int = 10,
    /** 저항선·ATR 계산에 쓰는 일봉 수. */
    val lookbackBars: Int = 90,
    /** 시장마다 하루 한 번 훑는 구성 종목 수(비중이 큰 순). 토스 호출 제한 위에 얹는 상한이다. 코드 기본값은 30이고 출고 파일(trading-rules.yml)이 100을 적는다(키를 빼면 뜻이 조용히 바뀌지 않게). */
    val scanMaxPerMarket: Int = 30,
    /** 한 순환에서 일봉을 받는 종목 수. 청산과 보호 주문이 훑기를 기다리지 않게 나눠서 한다. */
    val scanBatchPerCycle: Int = 10,
    /** 이 경로로 연 보유 종목의 청산 정책. 지지선 청산은 이 경로에만 쓰는 것이 운영 기본이다(ADR-0020). */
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

/**
 * 하락 뒤 반등 경로 (ADR-0024 2절, 백테스트 전용). 가격만 본다. 신호는 그 시장의 마지막 완결된 일봉에서만 낸다.
 * - 충분히 내렸다: 최근 [lookbackBars] 안의 최고 종가에서 그 뒤 최저 종가까지가 [minDrawdownAtr] x ATR 이상이다.
 * - 돌아섰다: 그 최저 종가 뒤에 확정된 스윙 저점이 있고, 마지막 종가가 그 저점 + [minBounceAtr] x ATR 이상이며 [smaDays]일 이동평균 위다.
 * - 너무 늦지 않았다: 마지막 종가가 최고 종가와 최저 종가의 중간보다 아래다.
 * 숫자는 제안값이고 데이터에 맞춰 고르지 않는다. 운영 엔진은 이 경로로 주문을 내지 않는다.
 */
data class ReboundRule(
    val enabled: Boolean = false,
    val id: String = "entry.rebound",
    val lookbackBars: Int = 60,
    val minDrawdownAtr: BigDecimal = BigDecimal("4.0"),
    val minBounceAtr: BigDecimal = BigDecimal("1.0"),
    val smaDays: Int = 5,
    /** 이 경로로 연 보유 종목의 최대 보유 거래일. */
    val maxHoldingTradingDays: Int = 10,
    /** 이 경로로 연 보유 종목의 청산 정책. 지지선 청산이고 손절은 반등의 저점 아래에 둔다. */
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
 * 진입 경로 C: 매매 의견 (ADR-0021 10절). 지정한 모델·프롬프트 버전의 매수 의견(확률 [minProbability] 이상, 판단 보류·늦음 아님, 기준 시간 안)이
 * 있는 종목 가운데 마지막 종가가 [smaDays]일 이동평균 위인 것을 산다. 의견은 어느 종목인지만 고른다. 주문은 규칙·한도·비상 정지가 정한다.
 * 의견의 매도·보유는 규칙에 쓰지 않는다. [model]은 의견 메시지의 model_id와 같아야 하고, [promptVersion]을 바꾸려면 규칙 version을 올린다.
 */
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

/**
 * 분위기 관문 (ADR-0021 10절). [paths]에 든 진입 경로의 신규 매수만, 그 종목 시장의 오늘 분위기로 막거나(위험 회피, unknown, 없음) 줄인다(중립 [neutralFactor]배).
 * 늘리지 않는다. 청산과 보호 주문은 보지 않는다. 분위기의 확률은 쓰지 않는다(상태만 쓴다).
 */
data class MoodGate(
    val enabled: Boolean = false,
    val paths: List<String> = listOf("entry.opinion"),
    val promptVersion: String = "mood-v1",
    val neutralFactor: BigDecimal = BigDecimal("0.5"),
)

/** 보유 종목이 따르는 청산 정책. 새로 연 종목만 [LEVEL]이고, 이 변경 전의 종목은 늘 [FIXED](고정 -5%·+10%)다. */
enum class ExitPolicy { FIXED, LEVEL }

/**
 * 지지선 손절·추적 손절·저항선 목표의 값 (ADR-0020). 경로의 `exitPolicy`가 [ExitPolicy.LEVEL]이면 그 경로로 새로 연 보유 종목이 이 값을 따른다.
 * 초기 손절 = 진입가 아래 가장 가까운 지지선 - [stopAtr] x ATR, 진입가에서 [minStopPct]~[maxStopPct]% 아래로 맞춘다. 지지선이 없으면 [fallbackStopPct]%.
 * 목표 = 진입가 위 다음 저항선, 없으면 +[fallbackTargetPct]%.
 * 추적 손절 = 종가가 진입가 + [trailStartAtr] x ATR 이상이 된 뒤, 진입 이후 최고 종가 - [trailAtr] x ATR로 손절을 올린다(내리지 않는다).
 * 수량 = min(종목당 한도로 살 수 있는 수량, [riskBudgetKrw] / (진입가 - 손절)).
 */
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
    /** 진입 1건의 목표 금액(원). */
    val targetAmountKrw: BigDecimal = BigDecimal("300000"),
    val nasdaqHalving: NasdaqHalving = NasdaqHalving(),
) {
    init {
        require(targetAmountKrw.signum() > 0) { "targetAmountKrw" }
    }
}

/** 선택 규칙(기본 꺼짐): 어젯밤 나스닥 등락이 [thresholdPct]보다 낮으면 국내 신규 매수 크기를 [factor]배로. */
data class NasdaqHalving(
    val enabled: Boolean = false,
    val thresholdPct: BigDecimal = BigDecimal("-1"),
    val factor: BigDecimal = BigDecimal("0.5"),
)

/** 지정가를 마지막 가격에서 얼마나 벗어나게 낼지(퍼센트). 매도는 아래로 내서 체결을 쉽게 한다. */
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

/** 규칙 묶음과 한도를 함께 보고 앞뒤가 맞지 않는 곳을 찾는다. 하나라도 있으면 엔진은 시작하지 않는다(fail closed). */
object RuleSetValidator {
    fun problems(
        rules: RuleSet,
        limits: TradingLimits,
        /**
         * 백테스트가 한 번의 실행에만 쓰는 사본을 검사하는가. 반등 경로(ADR-0024)는 이때만 켤 수 있다.
         * 운영 규칙 파일을 읽을 때는 false이고, 그때 `rebound.enabled: true`는 문제다(엔진은 시작하지 않는다).
         */
        backtestVariant: Boolean = false,
    ): List<String> {
        val out = mutableListOf<String>()
        if (rules.exit.stopLossPct.signum() >= 0) out += "exit.stopLossPct must be negative"
        rules.exit.takeProfitPct?.let { if (it.signum() <= 0) out += "exit.takeProfitPct must be positive" }
        if (rules.pricing.sellOffsetPct.signum() < 0) out += "pricing.sellOffsetPct must not be negative"
        if (rules.pricing.buyOffsetPct.signum() < 0) out += "pricing.buyOffsetPct must not be negative"
        if (rules.pricing.sellOffsetPct > limits.priceBandPct) out += "pricing.sellOffsetPct exceeds limits.priceBandPct"
        if (rules.pricing.buyOffsetPct > limits.priceBandPct) out += "pricing.buyOffsetPct exceeds limits.priceBandPct"
        if (rules.sizing.targetAmountKrw > limits.perSymbolMaxKrw) out += "sizing.targetAmountKrw exceeds limits.perSymbolMaxKrw"
        val halving = rules.sizing.nasdaqHalving
        if (halving.factor.signum() <= 0 || halving.factor > BigDecimal.ONE) out += "sizing.nasdaqHalving.factor must be in (0, 1]"
        if (rules.costs.roundTripKrPct.signum() < 0 || rules.costs.roundTripUsPct.signum() < 0) out += "costs must not be negative"
        rules.exit.negativeJudgmentMinProbability?.let {
            if (it.signum() <= 0 || it > BigDecimal.ONE) out += "exit.negativeJudgmentMinProbability must be in (0, 1]"
        }
        // 규칙 ID는 주문 기록과 경로별 성적의 열쇠다. 둘이 같으면 경로를 갈라 잴 수 없으므로 읽을 때 실패한다.
        val ids =
            listOf(
                rules.entry.id,
                rules.breakout.id,
                rules.opinion.id,
                rules.rebound.id,
                RuleEvaluator.STOP_LOSS,
                RuleEvaluator.TAKE_PROFIT,
                RuleEvaluator.NEGATIVE_JUDGMENT,
                RuleEvaluator.MAX_HOLDING,
                RuleEvaluator.PROTECTIVE,
                RuleEvaluator.LEVEL_STOP,
                RuleEvaluator.TRAILING_STOP,
                RuleEvaluator.LEVEL_TARGET,
                RuleEvaluator.PROTECTIVE_LEVEL,
                RuleEvaluator.PROTECTIVE_TRAILING,
            )
        ids.groupBy { it }.filter { it.value.size > 1 }.keys.forEach {
            out +=
                "rule id '$it' is used more than once (entry, breakout, opinion, rebound, exit and protective ids must be distinct)"
        }
        out += opinionProblems(rules)
        out += moodGateProblems(rules)
        if (rules.breakout.enabled && rules.scope != TradingScope.INDEX_MEMBERS) {
            out += "breakout.enabled requires scope INDEX_MEMBERS (the breakout candidates are index members)"
        }
        if (rules.rebound.enabled && !backtestVariant) {
            out +=
                "rebound.enabled is backtest-only: the engine does not trade the rebound path (ADR-0024). " +
                "Leave it off in the rules file and pick 'entry.rebound' per backtest run"
        }
        if (rules.rebound.enabled && rules.scope != TradingScope.INDEX_MEMBERS) {
            out += "rebound.enabled requires scope INDEX_MEMBERS (the rebound candidates are index members)"
        }
        if (rules.usesLevelExits && rules.levelExits.riskBudgetKrw > limits.dailyLossKrw) {
            out += "exits.riskBudgetKrw exceeds limits.dailyLossKrw (one stop-out would breach the daily loss limit)"
        }
        if (rules.usesLevelExits && rules.levelExits.riskBudgetKrw > limits.perSymbolMaxKrw) {
            out += "exits.riskBudgetKrw exceeds limits.perSymbolMaxKrw"
        }
        return out
    }

    /** 의견 경로의 설정 (ADR-0021 10절, fail closed). */
    private fun opinionProblems(rules: RuleSet): List<String> {
        val o = rules.opinion
        val out = mutableListOf<String>()
        if (o.id.isBlank()) out += "opinion.id must not be empty"
        if (o.minProbability.signum() <= 0 || o.minProbability > BigDecimal.ONE) out += "opinion.minProbability must be in (0, 1]"
        if (o.enabled && o.model.isBlank()) out += "opinion.enabled requires opinion.model (the model_id of the opinion messages)"
        if (o.enabled && o.promptVersion.isBlank()) out += "opinion.enabled requires opinion.promptVersion"
        return out
    }

    /** 분위기 관문의 설정 (ADR-0021 10절, fail closed). 나스닥 반감과 함께 켜면 같은 나스닥 등락으로 두 번 줄이므로 시작하지 않는다. */
    private fun moodGateProblems(rules: RuleSet): List<String> {
        val g = rules.moodGate
        val out = mutableListOf<String>()
        // 관문은 지금 의견 경로에만 연결돼 있다. 다른 경로를 적으면 문구와 달리 막지 못하므로(fail open) 시작하지 않는다.
        // 다른 경로에 붙이는 일은 새 version으로 따로 정한다(ADR-0021 10절).
        val gated = setOf(rules.opinion.id)
        if (g.paths.isEmpty()) out += "moodGate.paths must not be empty"
        g.paths.filter { it !in gated }.forEach {
            out += "moodGate.paths may only list the opinion path '${rules.opinion.id}', not '${it.take(40)}'"
        }
        if (g.paths.size != g.paths.toSet().size) out += "moodGate.paths has duplicates"
        if (g.neutralFactor.signum() <= 0 || g.neutralFactor > BigDecimal.ONE) out += "moodGate.neutralFactor must be in (0, 1]"
        if (g.enabled && g.promptVersion.isBlank()) out += "moodGate.enabled requires moodGate.promptVersion"
        if (g.enabled && rules.sizing.nasdaqHalving.enabled) {
            out += "moodGate.enabled and sizing.nasdaqHalving.enabled cannot both be on (the Nasdaq move is already in the mood score)"
        }
        return out
    }

    /**
     * 의견 경로의 진입 확률 기준이 의견에 저장된 판단 보류 기준값보다 낮으면 문제를 돌려준다(ADR-0021 10절 실행 중 확인).
     * 시작을 막지 않는다. 그 경로의 신규 진입만 끈다.
     */
    fun opinionThresholdProblem(
        rules: RuleSet,
        threshold: BigDecimal,
    ): String? =
        if (rules.opinion.minProbability < threshold) {
            "opinion.minProbability ${rules.opinion.minProbability.toPlainString()} is below the withhold threshold " +
                "${threshold.toPlainString()} stored on the opinions of ${rules.opinion.model}"
        } else {
            null
        }

    /**
     * 진입 확률 기준이 주 판정자의 판단 보류 기준값보다 낮으면 문제를 돌려준다(판단 보류인 판정으로 사게 된다).
     * 기준값은 app이 정하므로 규칙 파일을 읽는 시점이 아니라 기준값을 알 때(엔진이 시작할 때와 실행 중) 확인한다.
     * 이 문제는 엔진을 시작하지 못하게 하지 않는다. 신규 진입만 막고 청산과 보호 주문은 계속 돈다.
     */
    fun thresholdProblem(
        rules: RuleSet,
        threshold: BigDecimal,
    ): String? =
        if (rules.entry.minProbability < threshold) {
            "entry.minProbability ${rules.entry.minProbability.toPlainString()} is below the withhold threshold " +
                "${threshold.toPlainString()} of ${rules.primaryModel}"
        } else {
            null
        }
}
