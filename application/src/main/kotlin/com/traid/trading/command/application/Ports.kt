package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.DailyClose
import com.traid.trading.command.domain.IndicatorReading
import com.traid.trading.command.domain.JudgmentInput
import com.traid.trading.command.domain.OrderId
import com.traid.trading.command.domain.OrderKind
import com.traid.trading.command.domain.Side
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 증권사에 내는 주문 요청. 지정가만 있다. 보호 주문(PROTECTIVE)은 [limitPrice]가 발동 가격인 조건주문이다. */
data class BrokerOrderRequest(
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

    /** 응답이 시간 안에 오지 않았다. 주문이 들어갔는지 모른다. 다시 보내지 않는다. */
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

    /** 조회가 실패했다. 모르는 채로 둔다. */
    data object Error : BrokerLookup
}

/**
 * 주문 포트. 구현은 2단계에 `PaperBroker` 하나다. 토스 주문 어댑터는 ADR-0016을 통과하기 전에는 만들지 않는다.
 * [submit]은 [OrderGateway]만 부른다(한도 검사와 비상 정지 확인을 거치는 유일한 길).
 */
interface Broker {
    /** 같은 orderId로 다시 부르면 처음 결과를 돌려준다(멱등). */
    fun submit(request: BrokerOrderRequest): BrokerSubmitResult

    fun cancel(orderId: OrderId): BrokerCancelResult

    fun openOrders(): List<BrokerOrderState>

    fun positions(): List<BrokerPosition>

    /** 대사용 조회. 찾음, 증권사가 모르는 주문, 조회 실패를 구별한다. */
    fun find(orderId: OrderId): BrokerLookup

    /** 지난 호출 이후 새로 체결된 것. */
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

    /** [before] 이전에 끝난 일봉 종가 최근 [count]개, 오래된 것부터. */
    fun dailyCloses(
        symbol: Symbol,
        market: Market,
        before: LocalDate,
        count: Int,
    ): List<DailyClose>

    /** 원/달러 환율. */
    fun usdKrw(): BigDecimal
}

/** 시점 기준 입력. 구현은 [asOf] 이후에 생긴 값을 돌려주면 안 된다. */
interface JudgmentSource {
    /** decidedAt이 [notBefore] 이상 [asOf] 이하인 판정. */
    fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput>

    fun nasdaqChangePct(asOf: Instant): IndicatorReading?
}

fun interface WatchlistSource {
    fun watchlist(): List<Instrument>
}

/**
 * 비상 정지 단계 (ADR-0018).
 * PAUSE_ENTRIES(신규 매수 중지): 새 매수를 막고 살아 있는 진입 주문을 취소한다. 청산과 보호 주문은 계속 돈다.
 * HALT(전체 정지): 보호 주문을 포함해 살아 있는 주문을 모두 취소하고 아무 주문도 내지 않는다. 보유 종목은 그대로 둔다.
 */
enum class KillLevel { NONE, PAUSE_ENTRIES, HALT }

data class KillSwitchState(
    val level: KillLevel = KillLevel.NONE,
    val reason: String? = null,
    val since: Instant? = null,
    /** 정지를 낸 경로: "db", "file", "unreadable". 정지가 아니면 null. */
    val source: String? = null,
) {
    /** 호환용: true면 전체 정지(HALT). */
    constructor(stopped: Boolean, reason: String? = null, since: Instant? = null, source: String? = null) :
        this(if (stopped) KillLevel.HALT else KillLevel.NONE, reason, since, source)

    val stopped: Boolean get() = level != KillLevel.NONE
}

/** 비상 정지 DB 상태. 화면(app API)이 쓰고 engine이 읽는다. */
interface KillSwitchStore {
    /** 한 번도 쓴 적이 없으면 null(정지 아님). 읽지 못하면 예외. */
    fun read(): KillSwitchState?

    fun write(
        state: KillSwitchState,
        by: String,
        at: Instant,
    )
}

/** 비상 정지를 쓰는 쪽. 읽는 쪽은 [KillSwitch]다. */
class KillSwitchService(
    private val store: KillSwitchStore,
    private val clock: java.time.Clock,
) {
    fun pauseEntries(reason: String = "entries paused from screen") =
        store.write(KillSwitchState(KillLevel.PAUSE_ENTRIES, reason, clock.instant(), "db"), "app", clock.instant())

    fun halt(reason: String = "halted from screen") =
        store.write(KillSwitchState(KillLevel.HALT, reason, clock.instant(), "db"), "app", clock.instant())

    fun resume() = store.write(KillSwitchState(KillLevel.NONE, null, clock.instant()), "app", clock.instant())
}

/** 비상 정지 읽기. 쓰는 쪽(화면, engine 로컬 명령)은 infra가 맡는다. 읽지 못하면 정지로 본다. */
fun interface KillSwitch {
    fun state(): KillSwitchState
}

/** 휴장일 판단. 정규장 시간은 `common.MarketSessions`를 쓴다. */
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
    val mode: com.traid.trading.command.domain.TradingMode,
    val killSwitch: KillSwitchState,
    val lastCycleAt: Instant?,
    val lastCycleSummary: String?,
    /** 엔진 프로세스가 마지막으로 살아 있다고 쓴 시각. */
    val heartbeatAt: Instant? = null,
    val rulesVersion: String? = null,
    val rulesHash: String? = null,
    val tossConfigured: Boolean? = null,
    /** 신규 진입이 막힌 이유(토스 키 없음 등). 막히지 않았으면 null. */
    val entriesDisabledReason: String? = null,
    /** 입력별 신선도. true면 기준 시간보다 오래됐다. */
    val staleInputs: Map<String, Boolean> = emptyMap(),
    /** 사람이 봐야 하는 일: 풀리지 않은 UNKNOWN 주문, 반복 거절된 청산 주문, 순환 단계 실패. */
    val alerts: List<String> = emptyList(),
)

interface EngineStatusStore {
    fun save(status: EngineStatus)

    fun find(): EngineStatus?
}

/**
 * 여러 애그리거트(주문, 보유 종목, 하루 장부)를 함께 바꾸는 쓰기를 한 트랜잭션으로 묶는다.
 * "트랜잭션 하나에 애그리거트 하나" 원칙의 의도된 예외다(ADR-0018): 체결은 셋을 한꺼번에 바꿔야 하고 DB는 로컬 하나다.
 */
interface TransactionRunner {
    fun <T> inTransaction(block: () -> T): T

    /** 메모리 저장소와 백테스트용. 트랜잭션이 없다. */
    object PassThrough : TransactionRunner {
        override fun <T> inTransaction(block: () -> T): T = block()
    }
}
