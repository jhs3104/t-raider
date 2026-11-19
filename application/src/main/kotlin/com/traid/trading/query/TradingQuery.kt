package com.traid.trading.query

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

data class PositionView(
    val symbol: String,
    val market: Market,
    val quantity: Int,
    val avgCost: BigDecimal,
    /** 시세가 없으면 null. */
    val lastPrice: BigDecimal?,
    /** 평균 단가 대비 수익률(%). 시세가 없으면 null. */
    val returnPct: BigDecimal?,
    val openedAt: Instant,
    val entryRuleId: String,
    /** 짝 보호 주문의 발동 가격. 살아 있는 보호 주문이 없으면 null. */
    val protectiveStopPrice: BigDecimal?,
)

data class LimitsUsageView(
    val date: LocalDate,
    val ordersToday: Int,
    val maxOrdersPerDay: Int,
    /** 오늘 확정한 순손익(원). */
    val realizedPnlKrw: BigDecimal,
    val dailyLossKrw: BigDecimal,
    val holdings: Int,
    val maxHoldings: Int,
    val perSymbolMaxKrw: BigDecimal,
    /** 한도에 닿아 오늘 신규 매수를 멈춘 상태. */
    val buysHalted: Boolean,
)

/** 주문과 그 사유. 어떤 규칙이 어떤 숫자와 판정 때문에 냈는지 보여 준다. */
data class OrderView(
    val id: String,
    val mode: String,
    val status: String,
    val kind: String,
    val ruleId: String,
    val symbol: String,
    val market: Market,
    val side: String,
    val quantity: Int,
    val limitPrice: BigDecimal,
    val createdAt: Instant,
    val reason: String?,
    val inputValues: Map<String, String>,
    val judgmentIds: List<String>,
    val limits: LimitsUsageView,
    val fillPrice: BigDecimal?,
    /** 모의 체결이면 true. 실제보다 낙관적이다. */
    val optimisticFill: Boolean?,
)

data class EngineStatusView(
    val mode: String,
    val killSwitchStopped: Boolean,
    val killSwitchReason: String?,
    val lastCycleAt: Instant?,
    val lastCycleSummary: String?,
)

data class RuleStatView(
    val ruleId: String,
    val trades: Int,
    val wins: Int,
    val netPnlKrw: BigDecimal,
)

data class BacktestSummaryView(
    val ranAt: Instant,
    val ruleSetVersion: String,
    val from: LocalDate?,
    val to: LocalDate?,
    val tradeCount: Int,
    val netPnlKrw: BigDecimal,
    val maxDrawdownKrw: BigDecimal,
    val winRate: BigDecimal?,
    val byEntryRule: List<RuleStatView>,
    val byExitRule: List<RuleStatView>,
    /** 항상 true. 모의 체결은 실제보다 낙관적이다. */
    val optimistic: Boolean,
)

/** 화면용 조회. 쓰기는 없다. */
interface TradingQuery {
    fun positions(): List<PositionView>

    /** 최근 주문 [limit]건, 최신이 먼저. */
    fun orders(limit: Int): List<OrderView>

    fun limitsToday(): LimitsUsageView

    fun engineStatus(): EngineStatusView

    fun latestBacktest(): BacktestSummaryView?
}
