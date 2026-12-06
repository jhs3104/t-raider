package com.traid.trading.query

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 모의 장부(ADR-0037). 도메인의 PaperBook을 다른 컨텍스트와 화면에 내놓는 이름이다. */
enum class PaperBookView { RULES, TEAM }

data class PositionView(
    val book: PaperBookView,
    val symbol: String,
    val market: Market,
    val quantity: Int,
    val avgCost: BigDecimal,
    val lastPrice: BigDecimal?,
    val returnPct: BigDecimal?,
    val openedAt: Instant,
    val entryRuleId: String,
    val protectiveOrderPrice: BigDecimal?,
    val name: String? = null,
    val exitPolicy: String = "FIXED",
    val stopPrice: BigDecimal? = null,
    val targetPrice: BigDecimal? = null,
    val trailing: Boolean = false,
    val highestClose: BigDecimal? = null,
    val maxHoldingTradingDays: Int? = null,
)

data class LimitsUsageView(
    val book: PaperBookView,
    val date: LocalDate,
    val ordersToday: Int,
    val maxOrdersPerDay: Int,
    val realizedPnlKrw: BigDecimal,
    val dailyLossKrw: BigDecimal,
    val holdings: Int,
    val maxHoldings: Int,
    val perSymbolMaxKrw: BigDecimal,
    val buysHalted: Boolean,
)

data class OrderView(
    val id: String,
    val book: PaperBookView,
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
    val optimisticFill: Boolean?,
    val name: String? = null,
    val agentMessageIds: List<String> = emptyList(),
)

data class MembershipView(
    val market: Market,
    val usable: Boolean,
    val reason: String?,
    val refreshedAt: Instant?,
    val memberCount: Int,
)

data class SelectionView(
    val scope: String,
    val at: Instant,
    val markets: List<MembershipView>,
    val candidates: List<String>,
    val maxCandidates: Int,
    val qualified: Int,
    val passedMembership: Int,
    val entered: Int,
    val rejected: Int,
    val rejections: Map<String, Int>,
    val notEvaluated: String? = null,
    val paths: List<PathView> = emptyList(),
    val moods: List<MoodGateView> = emptyList(),
)

data class MoodGateView(
    val market: Market,
    val state: String,
    val sessionDate: LocalDate?,
    val messageId: String?,
    val factor: BigDecimal,
    val blockedReason: String?,
)

data class PathView(
    val id: String,
    val enabled: Boolean,
    val candidates: Int,
    val entered: Int,
    val rejected: Int,
    val rejections: Map<String, Int>,
    val scans: List<ScanView> = emptyList(),
)

data class ScanView(
    val market: Market,
    val barDate: LocalDate,
    val finished: Boolean,
    val total: Int,
    val scanned: Int,
    val hits: Int,
    val rejections: Map<String, Int>,
    val finishedAt: Instant?,
)

data class TradingStatusView(
    val mode: String,
    val heartbeatAt: Instant?,
    val heartbeatAgeSeconds: Long?,
    /** 심장박동이 90초 안에 있었다. */
    val engineAlive: Boolean,
    val killLevel: String,
    val killSwitchStopped: Boolean,
    val killSwitchSource: String?,
    val killSwitchReason: String?,
    /** 버튼은 실효 단계가 아니라 이 값으로 정한다. */
    val requestedKillLevel: String,
    val engineKillLevel: String?,
    val rulesVersion: String?,
    val rulesHash: String?,
    val staleInputs: Map<String, Boolean>,
    val tossConfigured: Boolean?,
    val entriesDisabledReason: String?,
    val lastCycleAt: Instant?,
    val lastCycleSummary: String?,
    val alerts: List<String>,
    val selection: SelectionView? = null,
)

data class ClosedTradeView(
    val book: PaperBookView,
    val symbol: String,
    val market: Market,
    val quantity: Int,
    val entryPrice: BigDecimal,
    val exitPrice: BigDecimal,
    val entryAt: Instant,
    val exitAt: Instant,
    val entryRuleId: String,
    val exitRuleId: String,
    val netPnlKrw: BigDecimal,
)

data class EquityPointView(
    val at: Instant,
    val pnlKrw: BigDecimal,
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
    val optimistic: Boolean,
    val priceOnly: Boolean,
    val note: String,
    val ordersSubmitted: Int,
    val refusals: Map<String, Int>,
    val trades: List<ClosedTradeView>,
    val equityCurve: List<EquityPointView>,
    val entryPaths: List<String> = emptyList(),
    val exitPolicy: String? = null,
    val exitByPath: Map<String, String> = emptyMap(),
    val chartFilter: Boolean = false,
)

/** ADR-0016 조건 3용 사실. 실거래 통과 기준은 RULES 장부로만 본다(ADR-0037). */
data class PaperStatsView(
    val firstOrderAt: Instant?,
    val ordersTotal: Int,
    val closedTrades: Int,
    val netPnlKrw: BigDecimal,
    val ordersWithoutRecord: Int,
    val pendingFxSettlements: Int,
)

data class GoLiveCriterionView(
    val id: String,
    val title: String,
    val current: BigDecimal?,
    val target: BigDecimal?,
    val unit: String,
    val met: Boolean,
    val note: String,
    /** 꺼진 진입 경로의 조건 2 항목은 비교용이라 false다(ADR-0021 11절). */
    val required: Boolean = true,
)

data class GoLiveGateView(
    val criteria: List<GoLiveCriterionView>,
    /** 채워도 실거래는 자동으로 켜지지 않는다. 사용자가 직접 켠다. */
    val allMet: Boolean,
)

interface GoLiveGateQuery {
    fun gate(): GoLiveGateView
}

/** 장부를 받는 조회는 장부를 적지 않으면 RULES 장부를 본다. 비상 정지와 엔진 상태는 장부와 상관없다. */
interface TradingQuery {
    fun positions(book: PaperBookView = PaperBookView.RULES): List<PositionView>

    fun orders(
        limit: Int,
        book: PaperBookView = PaperBookView.RULES,
    ): List<OrderView>

    /** 장부와 상관없이 ID로 찾는다. */
    fun order(id: String): OrderView?

    fun limitsToday(book: PaperBookView = PaperBookView.RULES): LimitsUsageView

    fun status(): TradingStatusView

    fun closedTrades(book: PaperBookView = PaperBookView.RULES): List<ClosedTradeView>

    fun latestBacktest(): BacktestSummaryView?

    fun paperStats(book: PaperBookView = PaperBookView.RULES): PaperStatsView
}
