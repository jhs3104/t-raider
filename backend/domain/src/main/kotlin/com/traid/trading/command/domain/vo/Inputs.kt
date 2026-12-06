package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.service.FxService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

enum class Side { BUY, SELL }

enum class OrderKind { ENTRY, EXIT, PROTECTIVE }

/** 실거래 모드는 없다. ADR-0016 통과 전에는 PAPER 하나뿐이다. */
enum class TradingMode { PAPER, }

enum class JudgmentDirection { POSITIVE, NEGATIVE, NEUTRAL }

enum class OpinionAction { BUY, SELL, HOLD }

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

data class DailyClose(
    val date: LocalDate,
    val close: BigDecimal,
)

data class SymbolSnapshot(
    val symbol: Symbol,
    val market: Market,
    val lastPrice: BigDecimal,
    val lastPriceAt: Instant,
    val closes: List<DailyClose>,
    val candles: List<DailyCandle> = emptyList(),
)

data class MarketSnapshot(
    val at: Instant,
    val symbols: Map<Symbol, SymbolSnapshot>,
    val entryCandidates: Set<Symbol>,
    /** 모르면 null이고, 그러면 미국 종목은 청산만 하고 진입하지 않는다. */
    val usdKrw: BigDecimal?,
    val breakoutSymbols: Set<Symbol> = emptySet(),
    val opinionSymbols: Set<Symbol> = emptySet(),
) {
    fun fx(market: Market): BigDecimal? = FxService.rateOrNull(market, usdKrw)
}

data class JudgmentInput(
    val id: String,
    val symbol: Symbol,
    val market: Market,
    val direction: JudgmentDirection,
    val probability: BigDecimal,
    val modelId: String,
    val decidedAt: Instant,
    val withheld: Boolean,
    val late: Boolean,
    val backfill: Boolean,
    /** 기준 가격 시각보다 먼저 끝난 판정만 true다(용어집 "매매 가능 판정"). */
    val actionable: Boolean,
    val articleIds: List<String> = emptyList(),
)

/** 의견은 종목만 고른다. 주문은 규칙이 정한다(ADR-0005). */
data class OpinionInput(
    val id: String,
    val symbol: Symbol,
    val market: Market,
    val modelId: String,
    val promptVersion: String,
    val action: OpinionAction,
    val probability: BigDecimal,
    val threshold: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val decidedAt: Instant,
    val triggerClusterId: String?,
)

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
    val nasdaqChangePct: IndicatorReading? = null,
    val breakouts: List<BreakoutHit> = emptyList(),
    val opinions: List<OpinionInput> = emptyList(),
    /** 읽지 못했으면 비어 있고, 그러면 분위기 관문 대상 경로는 사지 않는다. */
    val moods: List<MoodInput> = emptyList(),
    /** 백테스트만 채운다. 운영 엔진은 늘 비워 둔다(ADR-0024 2절). */
    val rebounds: List<ReboundHit> = emptyList(),
    /** exit.opinion_sell(ADR-0032)만 읽는다. 진입은 이 목록을 쓰지 않는다. 읽지 못했으면 비어 있다. */
    val exitOpinions: List<OpinionInput> = emptyList(),
    /** 규칙이 눌림목 경로를 켰을 때 채운다(ADR-0033, 0035 2단계). */
    val pullbacks: List<PullbackHit> = emptyList(),
    /** 시장 추세 관문이 켜졌을 때만 읽는다. 시장이 없으면 그 시장은 닫힌 것으로 본다(설계 4절). */
    val marketTrend: Map<Market, MarketTrendDecision> = emptyMap(),
    /** 뉴스 관문이 켜졌을 때만 읽는다. null이면 읽지 못한 것이고 관문이 닫힌다(설계 10절). */
    val newsGate: NewsGateInputs? = null,
)

/**
 * 뉴스 관문의 입력(ADR-0035 3단계). 판정은 주 판정자의 것을 판단 보류·늦음·소급 표시와 함께, 의견은 trading_opinion_v의 것을
 * 그대로 담는다. 거르는 일은 [com.traid.trading.command.domain.service.RuleEvaluatorService.newsGate]가 한다.
 */
data class NewsGateInputs(
    val judgments: List<JudgmentInput>,
    val opinions: List<OpinionInput>,
    /** 이미 막혀 저장된 후보. 같은 시장·종목·완결일이면 판정이 창을 벗어나도 그 신호는 사지 않는다. */
    val blocked: List<NewsGateBlockedCandidate> = emptyList(),
    /** 일봉 신호가 없는 경로(판정, 의견)의 완결일. 시장이 없으면 그 시장 후보는 관문이 닫힌다. */
    val completedBarDates: Map<Market, LocalDate> = emptyMap(),
)

/** 한 장부의 보유 종목과 열린 주문이다. 다른 장부의 것은 들지 않는다(ADR-0037). */
data class Portfolio(
    val book: PaperBook,
    val positions: List<Position> = emptyList(),
    val openBuySymbols: Set<Symbol> = emptySet(),
    val openSellSymbols: Set<Symbol> = emptySet(),
    val usedJudgmentIds: Set<String> = emptySet(),
    /** 가격 신호라서 AI 판정 ID와 섞지 않는다. */
    val usedBreakoutHitIds: Set<String> = emptySet(),
    val usedOpinionIds: Set<String> = emptySet(),
    /** UNKNOWN 주문이 있는 종목. 대사가 끝날 때까지 건드리지 않는다. */
    val unresolvedSymbols: Set<Symbol> = emptySet(),
    /** 종목당 한도에 더한다. */
    val pendingBuyNative: Map<Symbol, BigDecimal> = emptyMap(),
) {
    fun position(
        market: Market,
        symbol: Symbol,
    ): Position? =
        positions.firstOrNull { it.symbol == symbol }
            ?: positions.firstOrNull { it.market == market && Symbol.same(market, it.symbol, symbol) }

    private fun Set<Symbol>.has(
        market: Market,
        symbol: Symbol,
    ): Boolean = symbol in this || any { Symbol.same(market, it, symbol) }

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

    fun pendingBuy(
        market: Market,
        symbol: Symbol,
    ): BigDecimal =
        pendingBuyNative[symbol]
            ?: pendingBuyNative.entries
                .filter { Symbol.same(market, it.key, symbol) }
                .fold(BigDecimal.ZERO) { a, e -> a.add(e.value) }
}

data class InputSnapshot(
    val at: Instant,
    val values: Map<String, String>,
    val judgmentIds: List<String> = emptyList(),
    val agentMessageIds: List<String> = emptyList(),
)

/** 한도 검사를 통과해야 주문이 된다. */
data class OrderIntent(
    /** 이 장부의 보유 종목·하루 장부·한도로만 검사한다. */
    val book: PaperBook,
    val ruleId: String,
    val kind: OrderKind,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val quantity: Int,
    /** 보호 주문이면 발동 가격. */
    val limitPrice: BigDecimal,
    val lastPrice: BigDecimal,
    /** 환율을 모르면 null이다. 1로 채워 원화라고 부르지 않는다. */
    val notionalKrw: BigDecimal?,
    val snapshot: InputSnapshot,
    val protects: OrderId? = null,
) {
    /** 비상 정지의 신규 매수 중지와 시세 신선도 검사가 이 검사를 믿고 쓴다. */
    fun kindSideProblem(): String? =
        when {
            kind == OrderKind.ENTRY && side != Side.BUY -> "entry order must buy"
            (kind == OrderKind.EXIT || kind == OrderKind.PROTECTIVE) && side != Side.SELL -> "${kind.name.lowercase()} order must sell"
            else -> null
        }
}
