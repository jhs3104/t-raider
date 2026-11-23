package com.traid.trading.command.domain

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
    /**
     * 가격만 쓰는 변형. 판정 조건을 보지 않고 매매 대상 중 마지막 종가가 이동평균 위인 종목을 진입 대상으로 삼는다(청산은 같다).
     * 과거 일봉만으로 백테스트할 때 쓴다. 운영 엔진은 이 값을 켜지 않는다.
     */
    val priceOnly: Boolean = false,
) {
    init {
        require(version.isNotBlank()) { "version" }
        require(primaryModel.isNotBlank()) { "primaryModel" }
        require(!staleness.isNegative && !staleness.isZero) { "staleness" }
        require(!indicatorStaleness.isNegative && !indicatorStaleness.isZero) { "indicatorStaleness" }
        // 진입마다 손절 보호 주문을 짝으로 만들므로 손절은 필수다.
        require(exit.stopLossPct.signum() < 0) { "exit.stopLossPct must be negative (protective stop is mandatory)" }
    }
}

/** 진입: 주 판정자가 호재, 확률 [minProbability] 이상이고 마지막 종가가 [smaDays]일 이동평균 위. */
data class EntryRule(
    val id: String = "entry.judgment_sma",
    val minProbability: BigDecimal = BigDecimal("0.8"),
    val smaDays: Int = 20,
) {
    init {
        require(smaDays >= 1) { "smaDays" }
        require(minProbability.signum() > 0 && minProbability <= BigDecimal.ONE) { "minProbability" }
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
        return out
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
