package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.NewsGateBlock
import com.traid.trading.command.domain.vo.NewsGateBlockedCandidate
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Side
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 지정가만 있다. 보호 주문(PROTECTIVE)은 [limitPrice]가 발동 가격인 조건주문이다. */
data class BrokerOrderRequest(
    val book: PaperBook,
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val quantity: Int,
    val limitPrice: BigDecimal,
    val kind: OrderKind,
)

sealed interface BrokerSubmitResult {
    data object Accepted : BrokerSubmitResult

    data class Rejected(
        val reason: String,
    ) : BrokerSubmitResult

    /** 주문이 들어갔는지 모른다. 다시 보내지 않는다. */
    data object Timeout : BrokerSubmitResult
}

sealed interface BrokerCancelResult {
    data object Cancelled : BrokerCancelResult

    data class NotCancellable(
        val reason: String,
    ) : BrokerCancelResult
}

enum class BrokerOrderStatus { OPEN, FILLED, CANCELLED, REJECTED }

data class BrokerFill(
    val fillId: String,
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val quantity: Int,
    val price: BigDecimal,
    val fee: BigDecimal,
    val at: Instant,
    val optimistic: Boolean,
)

data class BrokerOrderState(
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val kind: OrderKind,
    val quantity: Int,
    val limitPrice: BigDecimal,
    val status: BrokerOrderStatus,
    val fill: BrokerFill? = null,
    val reason: String? = null,
)

data class BrokerPosition(
    val book: PaperBook,
    val symbol: Symbol,
    val market: Market,
    val quantity: Int,
    val avgPrice: BigDecimal,
)

sealed interface BrokerLookup {
    data class Found(
        val state: BrokerOrderState,
    ) : BrokerLookup

    /** 증권사가 확실히 모른다고 답했다. 주문은 도착하지 않았다. */
    data object NotFound : BrokerLookup

    data object Error : BrokerLookup
}

/**
 * 구현은 `PaperBroker` 하나다. 토스 주문 어댑터는 ADR-0016을 통과하기 전에는 만들지 않는다.
 * [submit]은 [OrderGateway]만 부른다.
 */
interface Broker {
    /** 같은 orderId로 다시 부르면 처음 결과를 돌려준다(멱등). */
    fun submit(request: BrokerOrderRequest): BrokerSubmitResult

    fun cancel(orderId: OrderId): BrokerCancelResult

    fun openOrders(): List<BrokerOrderState>

    fun positions(): List<BrokerPosition>

    fun find(orderId: OrderId): BrokerLookup

    fun pollFills(): List<BrokerFill>
}

data class Quote(
    val price: BigDecimal,
    val at: Instant,
)

interface QuoteSource {
    fun lastPrice(
        symbol: Symbol,
        market: Market,
    ): Quote?

    fun dailyCloses(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyClose>

    /** 기본 구현은 빈 목록이다(그 규칙은 진입하지 않는다). */
    fun dailyCandles(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyCandle> = emptyList()

    /** 낡은 값이 드러나게 받은 시각을 그대로 둔다. */
    fun usdKrwQuote(): Quote

    fun usdKrw(): BigDecimal = usdKrwQuote().price
}

/** 구현은 [asOf] 이후에 생긴 값을 돌려주면 안 된다. */
interface JudgmentSource {
    fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput>

    fun nasdaqChangePct(asOf: Instant): IndicatorReading?
}

/**
 * 뉴스 관문(ADR-0035 3단계)이 읽는 판정. DB 계약 뷰 `trading_judgment_v`에서 주 판정자의 판정을 판단 보류·늦음·소급 표시와 함께
 * 거르지 않고 돌려준다. 거르는 일은 RuleEvaluatorService.newsGate가 한다. 판정 시각이 [asOf]보다 늦은 것은 돌려주지 않는다.
 * 읽지 못하면 예외를 던지고, 부르는 쪽이 관문을 닫는다.
 */
fun interface RecentJudgmentSource {
    fun recentJudgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput>
}

/**
 * 뉴스 관문에 막힌 진입 후보(ADR-0035 3단계). engine만 쓴다. 같은 시장·종목·완결일은 처음 막힌 것 하나만 남는다.
 * [blocked]를 읽지 못하면 예외를 던지고, 부르는 쪽이 관문을 닫는다.
 */
interface NewsGateBlockStore {
    fun record(block: NewsGateBlock)

    fun blocked(symbols: Collection<Symbol>): List<NewsGateBlockedCandidate>

    companion object {
        val NONE =
            object : NewsGateBlockStore {
                override fun record(block: NewsGateBlock) = Unit

                override fun blocked(symbols: Collection<Symbol>): List<NewsGateBlockedCandidate> = emptyList()
            }
    }
}

/**
 * ADR-0021 10절. DB 계약 뷰 `trading_opinion_v`만 읽는다. 의견 시각이 [asOf]보다 늦은 것은 돌려주지 않는다.
 * 읽지 못하면 예외를 던지고, 부르는 쪽이 "없음"으로 본다(의견 경로는 사지 않는다).
 */
fun interface OpinionSource {
    fun opinions(
        notBefore: Instant,
        asOf: Instant,
    ): List<com.traid.trading.command.domain.vo.OpinionInput>

    companion object {
        val NONE = OpinionSource { _, _ -> emptyList() }
    }
}

/**
 * DB 계약 뷰 `trading_team_decision_v`만 읽는다(ADR-0037 1절). 엔진은 agent 패키지를 모른다.
 * [asOf]에 쓸 수 있는 결정(받아들여졌고, 결정 시각이 [asOf] 이전이고, 유효 기간이 남은 것)의 항목만 돌려준다.
 * 읽지 못하면 예외를 던지고, 부르는 쪽은 그 순환에서 팀 결정으로 주문하지 않는다.
 */
fun interface TeamDecisionSource {
    fun decisions(asOf: Instant): List<com.traid.trading.command.domain.vo.TeamDecisionInput>

    companion object {
        val NONE = TeamDecisionSource { emptyList() }
    }
}

/** DB 계약 뷰 `trading_mood_v`만 읽는다. 시점 기준이다. 읽지 못하면 예외(관문 대상 경로는 `mood_unavailable`). */
fun interface MoodSource {
    fun moods(asOf: Instant): List<com.traid.trading.command.domain.vo.MoodInput>

    companion object {
        val NONE = MoodSource { emptyList() }
    }
}

fun interface WatchlistSource {
    fun watchlist(): List<Instrument>
}

interface KillSwitchStore {
    /** 줄이 없으면 null(읽는 쪽이 정지로 본다). 읽지 못하면 예외. */
    fun read(): KillSwitchState?

    fun write(
        state: KillSwitchState,
        by: String,
        at: Instant,
    )

    /** [expected]와 단계·변경 시각이 같을 때만 쓴다. 읽은 뒤 사용자가 바꿨다면 쓰지 않고 false다. */
    fun writeIfUnchanged(
        expected: KillSwitchState?,
        state: KillSwitchState,
        by: String,
        at: Instant,
    ): Boolean
}

class KillSwitchUseCase(
    private val store: KillSwitchStore,
    private val clock: java.time.Clock,
) {
    fun pauseEntries(reason: String = "entries paused from screen") =
        store.write(KillSwitchState(KillLevel.PAUSE_ENTRIES, reason, clock.instant(), "db"), "app", clock.instant())

    fun halt(reason: String = "halted from screen") =
        store.write(KillSwitchState(KillLevel.HALT, reason, clock.instant(), "db"), "app", clock.instant())

    fun resume() = store.write(KillSwitchState(KillLevel.NONE, null, clock.instant()), "app", clock.instant())
}

/** 읽지 못하면 정지로 본다. */
fun interface KillSwitch {
    fun state(): KillSwitchState
}

fun interface TradingCalendar {
    fun isTradingDay(
        market: Market,
        date: LocalDate,
    ): Boolean
}

fun interface OrderIdGenerator {
    fun next(): OrderId
}

data class EngineStatus(
    val mode: com.traid.trading.command.domain.vo.TradingMode,
    val killSwitch: KillSwitchState,
    val lastCycleAt: Instant?,
    val lastCycleSummary: String?,
    val heartbeatAt: Instant? = null,
    val rulesVersion: String? = null,
    val rulesHash: String? = null,
    val tossConfigured: Boolean? = null,
    val entriesDisabledReason: String? = null,
    val staleInputs: Map<String, Boolean> = emptyMap(),
    val alerts: List<String> = emptyList(),
    val selection: SelectionStatus? = null,
)

data class MembershipStatus(
    val market: Market,
    val usable: Boolean,
    val reason: String?,
    val refreshedAt: Instant?,
    val memberCount: Int,
)

data class SelectionStatus(
    val scope: String,
    val at: Instant,
    val markets: List<MembershipStatus>,
    val candidates: List<String>,
    val maxCandidates: Int,
    val qualified: Int,
    val passedMembership: Int,
    val entered: Int,
    val rejected: Int,
    val rejections: Map<String, Int>,
    val notEvaluated: String? = null,
    val paths: List<PathStatus> = emptyList(),
    val moods: List<MoodStatus> = emptyList(),
)

data class MoodStatus(
    val market: Market,
    val state: String,
    val sessionDate: LocalDate?,
    val messageId: String?,
    val factor: BigDecimal,
    val blockedReason: String?,
)

data class PathStatus(
    val id: String,
    val enabled: Boolean,
    val candidates: Int,
    val entered: Int,
    val rejected: Int,
    val rejections: Map<String, Int>,
    val scans: List<ScanStatus> = emptyList(),
)

data class ScanStatus(
    val market: Market,
    val barDate: java.time.LocalDate,
    val finished: Boolean,
    val total: Int,
    val scanned: Int,
    val hits: Int,
    val rejections: Map<String, Int>,
    val finishedAt: Instant?,
)

object StatusReason {
    const val LIMIT_PREFIX = "limit:"
    const val BROKER_REJECTED = "broker_rejected"
    const val ENTRIES_BLOCKED = "entries_blocked"

    const val OPINION_INPUT_UNREADABLE = "opinion_input_unreadable"
}

/**
 * 시장 추세 관문(ADR-0033, 설계 4절)이 읽는 지수 종가. [before]보다 앞선 완결 일봉에서 최근 [count]개다.
 * 백테스트는 [IndexBarSource]로 받은 지수 일봉으로 만들고, 모의 엔진은 토스에서 읽는다(ADR-0035 2단계).
 */
fun interface IndexCloseSource {
    fun closes(
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyClose>
}

/** 읽지 못하면 예외를 던진다(읽는 쪽이 "없음"으로 본다). */
fun interface IndexMembershipSource {
    fun read(): IndexMembership
}

interface EngineStatusStore {
    fun save(status: EngineStatus)

    fun find(): EngineStatus?
}

/** "트랜잭션 하나에 애그리거트 하나" 원칙의 의도된 예외다(ADR-0018). 체결은 주문·보유 종목·하루 장부를 한꺼번에 바꿔야 한다. */
interface TransactionRunner {
    fun <T> inTransaction(block: () -> T): T

    object PassThrough : TransactionRunner {
        override fun <T> inTransaction(block: () -> T): T = block()
    }
}
