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
    val protectiveOrderPrice: BigDecimal?,
    /** 종목 이름. 조회 계층이 아니라 화면 API가 채운다(계좌, 상장 종목, 토스 순). 못 찾으면 null. */
    val name: String? = null,
    /** 청산 정책(ADR-0020). FIXED는 옛 고정 손절·익절이고, LEVEL은 지지선 손절·추적 손절·저항선 목표다. */
    val exitPolicy: String = "FIXED",
    /** LEVEL 정책의 현재 손절(보호 주문) 가격과 목표 가격. FIXED면 null. */
    val stopPrice: BigDecimal? = null,
    val targetPrice: BigDecimal? = null,
    /** 추적 손절이 시작됐는가(손절이 진입 이후 최고 종가를 따라 올라간다). */
    val trailing: Boolean = false,
    /** 진입 이후 최고 종가. LEVEL이 아니면 null. */
    val highestClose: BigDecimal? = null,
    /** 이 종목의 최대 보유 거래일. 규칙 파일 값을 따르면 null. */
    val maxHoldingTradingDays: Int? = null,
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
    val name: String? = null,
    /** 이 주문이 기댄 에이전트 메시지(의견 경로: 의견 ID, 분위기 ID). 흐름 화면이 주문에서 기사까지 거슬러 올라가는 길이다(ADR-0021). */
    val agentMessageIds: List<String> = emptyList(),
)

/** 한 시장의 지수 구성 종목 상태. usable이 false면 그 시장은 신규 진입을 하지 않는다(청산은 계속). */
data class MembershipView(
    val market: Market,
    val usable: Boolean,
    val reason: String?,
    /** 구성 종목을 마지막으로 받은 시각. 없으면 null. */
    val refreshedAt: Instant?,
    val memberCount: Int,
)

/**
 * 마지막 순환의 후보 선정 숫자(ADR-0018 보강 5). scope는 INDEX_MEMBERS 또는 WATCHLIST다.
 * qualified: 진입 판정이 있는 종목 수, passedMembership: 그 가운데 매매 대상인 종목 수, entered: 주문이 나간 종목 수,
 * rejected: 못 들어간 종목 수이고 rejections가 사유별로 센다(건수가 많은 순). 비밀값은 없다.
 */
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
    /** 마지막 순환이 후보를 평가하지 않았다면 그 이유(전체 정지, 평가 실패). 이때 숫자는 모두 비어 있다. */
    val notEvaluated: String? = null,
    /** 진입 경로별 숫자(ADR-0020). 위 숫자는 판정 경로(A)의 것이다. */
    val paths: List<PathView> = emptyList(),
    /** 시장별 오늘 분위기와 관문 결과(ADR-0021). 관문이 꺼져 있으면 비어 있다. */
    val moods: List<MoodGateView> = emptyList(),
)

/** 한 시장의 오늘 분위기와 분위기 관문의 결과. state는 RISK_ON, NEUTRAL, RISK_OFF, UNKNOWN, UNAVAILABLE. */
data class MoodGateView(
    val market: Market,
    val state: String,
    val sessionDate: LocalDate?,
    val messageId: String?,
    val factor: BigDecimal,
    val blockedReason: String?,
)

/** 진입 경로 하나(`entry.judgment_sma`, `entry.breakout`)의 마지막 순환 숫자. */
data class PathView(
    val id: String,
    val enabled: Boolean,
    val candidates: Int,
    val entered: Int,
    val rejected: Int,
    val rejections: Map<String, Int>,
    /** 돌파 경로의 하루 한 번 훑기(시장별). 판정 경로는 비어 있다. */
    val scans: List<ScanView> = emptyList(),
)

data class ScanView(
    val market: Market,
    /** 신호를 본 마지막 완결된 일봉의 날짜. */
    val barDate: LocalDate,
    val finished: Boolean,
    val total: Int,
    val scanned: Int,
    val hits: Int,
    val rejections: Map<String, Int>,
    val finishedAt: Instant?,
)

/** 화면용 엔진 상태. killLevel은 NONE, PAUSE_ENTRIES, HALT. source는 db, file, unreadable. */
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
    /** 앱이 읽은 요청(DB와 정지 파일). 버튼은 실효 단계가 아니라 이 값으로 정한다. */
    val requestedKillLevel: String,
    /** 최근 순환에서 엔진이 본 단계. 최근 보고가 없으면 null. */
    val engineKillLevel: String?,
    val rulesVersion: String?,
    val rulesHash: String?,
    /** 입력 이름별로 기준 시간보다 오래됐는가. */
    val staleInputs: Map<String, Boolean>,
    val tossConfigured: Boolean?,
    val entriesDisabledReason: String?,
    val lastCycleAt: Instant?,
    val lastCycleSummary: String?,
    /** 풀리지 않은 UNKNOWN 주문, 반복 거절된 청산, 순환 단계 실패. 비어 있지 않으면 사람이 봐야 한다. */
    val alerts: List<String>,
    /** 마지막 순환의 후보 선정 결과. 엔진이 아직 순환하지 않았으면 null. */
    val selection: SelectionView? = null,
)

data class ClosedTradeView(
    val symbol: String,
    val market: Market,
    val quantity: Int,
    val entryPrice: BigDecimal,
    val exitPrice: BigDecimal,
    val entryAt: Instant,
    val exitAt: Instant,
    val entryRuleId: String,
    val exitRuleId: String,
    /** 비용을 뺀 순손익(원). */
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
    /** 항상 true. 모의 체결은 실제보다 낙관적이다. */
    val optimistic: Boolean,
    /** true면 판정 조건 없이 가격만 쓴 백테스트다. 판정에 기댄 규칙의 성적이 아니다. */
    val priceOnly: Boolean,
    val note: String,
    val ordersSubmitted: Int,
    val refusals: Map<String, Int>,
    val trades: List<ClosedTradeView>,
    val equityCurve: List<EquityPointView>,
    /** 이 실행에서 켠 진입 경로의 규칙 ID. 변형 기능 이전의 옛 기록은 비어 있다. */
    val entryPaths: List<String> = emptyList(),
    /** 이 실행의 청산 방식: FIXED(고정 손절·익절) 또는 LEVEL(지지선 손절·저항선 목표). 옛 기록은 null이다. */
    val exitPolicy: String? = null,
    /** 켠 진입 경로마다 새로 연 보유 종목이 따른 청산 정책(규칙 ID -> FIXED|LEVEL). [exitPolicy]가 null이어도 경로별 값이 있다. */
    val exitByPath: Map<String, String> = emptyMap(),
    /** 이 실행에서 판정 경로에 차트 거름망(저항선까지 남은 자리, 내려오는 추세선)을 걸었는가. 옛 기록은 false다. */
    val chartFilter: Boolean = false,
)

/** 모의 운용 기록에서 센 통과 기준(ADR-0016 조건 3)용 사실. */
data class PaperStatsView(
    val firstOrderAt: Instant?,
    val ordersTotal: Int,
    val closedTrades: Int,
    /** 비용을 뺀 순손익(원). */
    val netPnlKrw: BigDecimal,
    /** 규칙 ID나 입력 스냅샷이 비어 있는 주문 수. 0이어야 한다. */
    val ordersWithoutRecord: Int,
    /** 환율을 몰라서 원화로 확정하지 못한 체결 수. */
    val pendingFxSettlements: Int,
)

/** 통과 기준 한 항목. current와 target은 단위(unit)로 읽는 숫자이고, 숫자로 못 재는 항목은 current가 null이다. */
data class GoLiveCriterionView(
    val id: String,
    val title: String,
    val current: BigDecimal?,
    val target: BigDecimal?,
    val unit: String,
    val met: Boolean,
    val note: String,
    /** 통과에 필요한 항목인가. 꺼진 진입 경로의 조건 2 항목은 비교용이라 false다(ADR-0021 11절). */
    val required: Boolean = true,
)

data class GoLiveGateView(
    val criteria: List<GoLiveCriterionView>,
    /** 필요한 항목을 모두 채웠는가. 채워도 실거래는 자동으로 켜지지 않는다(사용자가 직접 켠다). */
    val allMet: Boolean,
)

/** 실거래 통과 기준 진행. 읽기 전용이다. */
interface GoLiveGateQuery {
    fun gate(): GoLiveGateView
}

/** 화면용 조회. 쓰기는 없다. */
interface TradingQuery {
    fun positions(): List<PositionView>

    /** 최근 주문 [limit]건, 최신이 먼저. */
    fun orders(limit: Int): List<OrderView>

    /** 주문 하나. 없으면 null. */
    fun order(id: String): OrderView? = orders(Int.MAX_VALUE).firstOrNull { it.id == id }

    fun limitsToday(): LimitsUsageView

    fun status(): TradingStatusView

    fun closedTrades(): List<ClosedTradeView>

    fun latestBacktest(): BacktestSummaryView?

    fun paperStats(): PaperStatsView
}
