package com.traid.trading.command.domain

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

enum class Side { BUY, SELL }

enum class OrderKind { ENTRY, EXIT, PROTECTIVE }

/** 실거래 모드는 없다. ADR-0016 통과 전에는 PAPER 하나뿐이다. */
enum class TradingMode { PAPER, }

/** 판정 컨텍스트의 enum을 가져오지 않고 같은 이름으로 따로 둔다. */
enum class JudgmentDirection { POSITIVE, NEGATIVE, NEUTRAL }

/** 매매 의견의 방향. agent 컨텍스트의 enum을 가져오지 않고 trading이 따로 둔다(뷰의 문자열은 infra가 바꾼다, ADR-0021). */
enum class OpinionAction { BUY, SELL, HOLD }

/** 시장 분위기. agent 컨텍스트의 enum을 가져오지 않고 trading이 따로 둔다. */
enum class MoodState { RISK_ON, NEUTRAL, RISK_OFF, UNKNOWN }

@JvmInline
value class OrderId(
    val value: String,
) {
    init {
        require(value.isNotBlank()) { "orderId" }
    }

    override fun toString(): String = value
}

/** 마지막 종가(완결된 일봉). */
data class DailyClose(
    val date: LocalDate,
    val close: BigDecimal,
)

data class SymbolSnapshot(
    val symbol: Symbol,
    val market: Market,
    val lastPrice: BigDecimal,
    val lastPriceAt: Instant,
    /** 오늘 이전에 끝난 일봉 종가, 오래된 것부터. */
    val closes: List<DailyClose>,
    /** 완결된 일봉(시가·고가·저가·종가·거래량), 오래된 것부터. 지지·저항선이 필요한 규칙(ADR-0020)이 쓰고, 없으면 비어 있다. */
    val candles: List<DailyCandle> = emptyList(),
)

/** 현지 통화를 원화로 바꾸는 환율. 환산 규칙은 이 한 곳에만 둔다. 국내는 1, 미국은 원/달러. */
object Fx {
    fun rate(
        market: Market,
        usdKrw: BigDecimal,
    ): BigDecimal = if (market == Market.US) usdKrw else BigDecimal.ONE

    /** 원화 환산은 이 곳 하나다. */
    fun toKrw(
        native: BigDecimal,
        rate: BigDecimal,
    ): BigDecimal = native.multiply(rate)

    /** 환율을 모를 수 있을 때. 국내는 늘 1이고 미국은 모르면 null이다(1로 채우지 않는다). */
    fun rateOrNull(
        market: Market,
        usdKrw: BigDecimal?,
    ): BigDecimal? = if (market == Market.US) usdKrw else BigDecimal.ONE

    /** 미국이 아니면 환율을 묻지 않는다(환율 조회가 막혀도 국내 종목은 처리한다). */
    fun rate(
        market: Market,
        usdKrw: () -> BigDecimal,
    ): BigDecimal = if (market == Market.US) usdKrw() else BigDecimal.ONE
}

data class MarketSnapshot(
    val at: Instant,
    val symbols: Map<Symbol, SymbolSnapshot>,
    /** 이번 순환에 진입할 수 있는 종목(후보). 관심 종목 범위면 관심 종목, 지수 구성 종목 범위면 선정한 후보다. */
    val entryCandidates: Set<Symbol>,
    /** 원/달러 환율. 모르면 null이다(미국 종목의 청산만 평가하고 진입은 하지 않는다). */
    val usdKrw: BigDecimal?,
    /** [entryCandidates] 가운데 가격 신호 경로의 후보: 돌파 경로(B)와, 백테스트에서만 있는 반등 경로. 판정 경로(A)의 후보가 아니다. */
    val breakoutSymbols: Set<Symbol> = emptySet(),
    /** [entryCandidates] 가운데 의견 경로(C)의 후보. 나머지(B, C가 아닌 것)는 판정 경로(A)의 후보다. */
    val opinionSymbols: Set<Symbol> = emptySet(),
) {
    fun fx(market: Market): BigDecimal? = Fx.rateOrNull(market, usdKrw)
}

/** 판정 1건의 매매용 사본. 모든 플래그는 판정 쪽에서 계산해서 넘긴다. */
data class JudgmentInput(
    val id: String,
    val symbol: Symbol,
    val market: Market,
    val direction: JudgmentDirection,
    val probability: BigDecimal,
    val modelId: String,
    /** 판정이 끝난 시각. */
    val decidedAt: Instant,
    val withheld: Boolean,
    val late: Boolean,
    val backfill: Boolean,
    /** 매매 가능 판정(용어집): 기준 가격 시각보다 먼저 끝났다. */
    val actionable: Boolean,
    val articleIds: List<String> = emptyList(),
)

/** 매매 의견 1건의 매매용 사본(계약 뷰 `trading_opinion_v`). 의견은 어느 종목인지만 고른다. */
data class OpinionInput(
    val id: String,
    val symbol: Symbol,
    val market: Market,
    val modelId: String,
    val promptVersion: String,
    val action: OpinionAction,
    val probability: BigDecimal,
    /** 의견을 저장할 때 적용한 판단 보류 기준값. */
    val threshold: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val decidedAt: Instant,
    val triggerClusterId: String?,
)

/** 시장 분위기 1건의 매매용 사본(계약 뷰 `trading_mood_v`). */
data class MoodInput(
    val id: String,
    val market: Market,
    val sessionDate: LocalDate,
    val promptVersion: String,
    val state: MoodState,
    val late: Boolean,
    val decidedAt: Instant,
)

data class IndicatorReading(
    val value: BigDecimal,
    val observedAt: Instant,
)

data class RuleInputs(
    val judgments: List<JudgmentInput>,
    /** 어젯밤 나스닥 등락(%). */
    val nasdaqChangePct: IndicatorReading? = null,
    /** 돌파 경로(B)의 신호. 그 시장의 마지막 완결된 일봉에서 낸 것이고, 종목이 후보일 때만 쓴다. */
    val breakouts: List<BreakoutHit> = emptyList(),
    /** 의견 경로(C)의 후보 의견. 종목이 후보일 때만 쓴다. */
    val opinions: List<OpinionInput> = emptyList(),
    /** 시장 분위기(시점 기준). 읽지 못했으면 비어 있다(관문 대상 경로는 사지 않는다). */
    val moods: List<MoodInput> = emptyList(),
    /** 반등 경로의 신호 (ADR-0024 2절). 백테스트만 채운다. 운영 엔진의 순환은 늘 비워 둔다. */
    val rebounds: List<ReboundHit> = emptyList(),
)

data class Position(
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val avgCost: BigDecimal,
    /** 아직 팔지 않은 수량에 해당하는 진입 비용(현지 통화). */
    val entryFee: BigDecimal,
    val openedAt: Instant,
    val entryRuleId: String,
    val entryOrderId: OrderId,
    val initialQuantity: Int = quantity,
    /** 일부 청산으로 이미 확정한 순손익(현지 통화). */
    val realizedNative: BigDecimal = BigDecimal.ZERO,
    /** 이 종목이 따르는 청산 정책. 이 변경 전에 연 종목은 FIXED다. 한 번 정하면 다시 계획하지 않는다. */
    val exitPolicy: ExitPolicy = ExitPolicy.FIXED,
    /** LEVEL 정책의 현재 손절 가격(보호 주문 가격). 올리기만 한다. FIXED면 null. */
    val stopPrice: BigDecimal? = null,
    /** LEVEL 정책의 목표 가격. FIXED면 null. */
    val targetPrice: BigDecimal? = null,
    /** 진입 때의 ATR(추적 손절의 폭 기준). */
    val entryAtr: BigDecimal? = null,
    /** 진입 이후 최고 종가(완결된 일봉). */
    val highestClose: BigDecimal? = null,
    /** 추적 손절이 시작됐다(한 번 시작하면 계속된다). */
    val trailing: Boolean = false,
    /** 이 종목의 최대 보유 거래일. null이면 `exit.maxHoldingTradingDays`를 쓴다(옛 종목). */
    val maxHoldingTradingDays: Int? = null,
) {
    fun openedOn(): LocalDate = MarketSessions.tradingDateOf(market, openedAt)
}

data class Portfolio(
    val positions: List<Position> = emptyList(),
    /** 진입 주문이 아직 살아 있는 종목. */
    val openBuySymbols: Set<Symbol> = emptySet(),
    /** 청산 주문이 아직 살아 있는 종목. */
    val openSellSymbols: Set<Symbol> = emptySet(),
    /** 이미 주문을 낸 판정 ID. 같은 판정으로 다시 사지 않는다. */
    val usedJudgmentIds: Set<String> = emptySet(),
    /** 이미 주문을 낸 가격 신호(`breakout:종목:일봉 날짜`, 백테스트의 `rebound:종목:일봉 날짜`). 가격 사실이라 AI 판정 ID와 섞지 않는다. */
    val usedBreakoutHitIds: Set<String> = emptySet(),
    /** 이미 주문을 낸 매매 의견 ID. 같은 의견으로 다시 사지 않는다(판정 ID와 섞지 않는다, ADR-0021). */
    val usedOpinionIds: Set<String> = emptySet(),
    /** UNKNOWN 주문이 있는 종목. 대사가 끝날 때까지 건드리지 않는다. */
    val unresolvedSymbols: Set<Symbol> = emptySet(),
    /** 아직 체결되지 않은 매수 주문의 종목별 금액(현지 통화) = 지정가 x 수량. 종목당 한도에 더한다. */
    val pendingBuyNative: Map<Symbol, BigDecimal> = emptyMap(),
) {
    /**
     * 보유 종목을 찾는다. 정확히 같은 코드를 먼저 찾고, 없을 때만 [market]의 모양으로 맞춰 같은 종목을 찾는다
     * (BRK-B, BRK.B). 옛 행이 다른 모양으로 남아 있어도 정확한 행을 가리지 못한다.
     */
    fun position(
        market: Market,
        symbol: Symbol,
    ): Position? =
        positions.firstOrNull { it.symbol == symbol }
            ?: positions.firstOrNull { it.market == market && SymbolForm.same(market, it.symbol, symbol) }

    private fun Set<Symbol>.has(
        market: Market,
        symbol: Symbol,
    ): Boolean = symbol in this || any { SymbolForm.same(market, it, symbol) }

    fun hasOpenBuy(
        market: Market,
        symbol: Symbol,
    ): Boolean = openBuySymbols.has(market, symbol)

    fun hasOpenSell(
        market: Market,
        symbol: Symbol,
    ): Boolean = openSellSymbols.has(market, symbol)

    fun isUnresolved(
        market: Market,
        symbol: Symbol,
    ): Boolean = unresolvedSymbols.has(market, symbol)

    /** 아직 체결되지 않은 같은 종목 매수 금액(현지 통화). 정확히 같은 코드가 있으면 그것만, 없으면 같은 종목의 합이다. */
    fun pendingBuy(
        market: Market,
        symbol: Symbol,
    ): BigDecimal =
        pendingBuyNative[symbol]
            ?: pendingBuyNative.entries
                .filter { SymbolForm.same(market, it.key, symbol) }
                .fold(BigDecimal.ZERO) { a, e -> a.add(e.value) }
}

/** 주문을 낸 이유가 된 숫자와 판정 ID, 에이전트 메시지 ID(의견, 분위기). 주문마다 그대로 남긴다. */
data class InputSnapshot(
    val at: Instant,
    val values: Map<String, String>,
    val judgmentIds: List<String> = emptyList(),
    val agentMessageIds: List<String> = emptyList(),
)

/** 규칙이 낸 주문 의도. 한도 검사를 통과해야 주문이 된다. */
data class OrderIntent(
    val ruleId: String,
    val kind: OrderKind,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val quantity: Int,
    /** 지정가. 보호 주문이면 발동 가격. */
    val limitPrice: BigDecimal,
    /** 결정 시점의 마지막 가격. */
    val lastPrice: BigDecimal,
    /** 원화 환산 금액. 환율을 모르면 null이다(1로 두고 원화라고 부르지 않는다). */
    val notionalKrw: BigDecimal?,
    val snapshot: InputSnapshot,
    val protects: OrderId? = null,
) {
    /**
     * 종류와 방향이 맞지 않으면 이유를 돌려준다: 진입(ENTRY)은 매수, 청산(EXIT)과 보호 주문(PROTECTIVE)은 매도다.
     * 비상 정지의 신규 매수 중지와 시세 신선도 검사는 이 검사를 통과한 종류를 믿고 쓴다.
     */
    fun kindSideProblem(): String? =
        when {
            kind == OrderKind.ENTRY && side != Side.BUY -> "entry order must buy"
            (kind == OrderKind.EXIT || kind == OrderKind.PROTECTIVE) && side != Side.SELL -> "${kind.name.lowercase()} order must sell"
            else -> null
        }
}
