package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.DailyClose
import com.traid.trading.command.domain.IndicatorReading
import com.traid.trading.command.domain.JudgmentSignal
import com.traid.trading.command.domain.OrderId
import com.traid.trading.command.domain.OrderKind
import com.traid.trading.command.domain.Side
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 증권사에 내는 주문 요청. 지정가만 있다. 보호 주문(PROTECTIVE_STOP)은 [limitPrice]가 발동 가격인 조건주문이다. */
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

    /** 대사용 조회. 증권사가 모르는 주문이면 null. */
    fun find(orderId: OrderId): BrokerOrderState?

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
interface SignalSource {
    /** decidedAt이 [notBefore] 이상 [asOf] 이하인 판정. */
    fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentSignal>

    fun nasdaqChangePct(asOf: Instant): IndicatorReading?
}

fun interface WatchlistSource {
    fun watchlist(): List<Instrument>
}

data class KillSwitchState(
    val stopped: Boolean,
    val reason: String? = null,
    val since: Instant? = null,
)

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
)

interface EngineStatusStore {
    fun save(status: EngineStatus)

    fun find(): EngineStatus?
}
