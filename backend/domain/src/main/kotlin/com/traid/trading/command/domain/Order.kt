package com.traid.trading.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant

enum class OrderStatus {
    CREATED,
    SUBMITTED,
    FILLED,
    CANCELLED,
    REJECTED,

    /** 응답이 시간 안에 오지 않았다. 대사로만 풀고, 다시 보내지 않는다. */
    UNKNOWN,
    ;

    val terminal: Boolean get() = this == FILLED || this == CANCELLED || this == REJECTED
    val open: Boolean get() = this == CREATED || this == SUBMITTED || this == UNKNOWN
}

class IllegalOrderTransition(
    val orderId: OrderId,
    val from: OrderStatus,
    val to: String,
) : IllegalStateException("order $orderId: illegal transition $from -> $to")

data class Fill(
    val fillId: String,
    val orderId: OrderId,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val quantity: Int,
    val price: BigDecimal,
    /** 비용 가정으로 계산한 수수료·세금(현지 통화). */
    val fee: BigDecimal,
    val at: Instant,
    /** 모의 체결은 일부 체결과 대기열이 없어서 실제보다 낙관적이다. */
    val optimistic: Boolean,
)

/** UNKNOWN을 푸는 대사 결과. UNKNOWN에서 나가는 유일한 길이다. */
sealed interface Resolution {
    data class Filled(
        val fill: Fill,
    ) : Resolution

    data object StillOpen : Resolution

    data class Cancelled(
        val reason: String,
    ) : Resolution

    data class Rejected(
        val reason: String,
    ) : Resolution
}

/**
 * 주문. 불변 값이고 상태 전이는 새 값을 돌려준다. 허용하지 않는 전이는 예외다.
 * CREATED -> SUBMITTED -> FILLED | CANCELLED | REJECTED, SUBMITTED -> UNKNOWN -> (대사로만) 나머지.
 */
data class Order(
    /** engine이 만든 ID. 멱등 키다. */
    val id: OrderId,
    val mode: TradingMode,
    val kind: OrderKind,
    val ruleId: String,
    val symbol: Symbol,
    val market: Market,
    val side: Side,
    val quantity: Int,
    /** 지정가. 보호 주문이면 발동 가격. */
    val limitPrice: BigDecimal,
    val lastPriceAtDecision: BigDecimal,
    val protects: OrderId?,
    val inputSnapshot: InputSnapshot,
    val limitsState: LimitsState,
    val status: OrderStatus,
    val createdAt: Instant,
    val updatedAt: Instant,
    val reason: String? = null,
    val fill: Fill? = null,
) {
    fun submit(at: Instant): Order = move(OrderStatus.SUBMITTED, at, setOf(OrderStatus.CREATED))

    fun markUnknown(
        at: Instant,
        reason: String,
    ): Order = move(OrderStatus.UNKNOWN, at, setOf(OrderStatus.SUBMITTED), reason)

    fun fill(fill: Fill): Order =
        move(OrderStatus.FILLED, fill.at, setOf(OrderStatus.SUBMITTED))
            .also {
                require(fill.orderId == id && fill.quantity == quantity) { "whole fill only" }
            }.copy(fill = fill)

    fun cancel(
        at: Instant,
        reason: String,
    ): Order = move(OrderStatus.CANCELLED, at, setOf(OrderStatus.CREATED, OrderStatus.SUBMITTED), reason)

    fun reject(
        at: Instant,
        reason: String,
    ): Order = move(OrderStatus.REJECTED, at, setOf(OrderStatus.CREATED, OrderStatus.SUBMITTED), reason)

    /** UNKNOWN을 푼다. UNKNOWN이 아니면 예외. */
    fun resolve(
        resolution: Resolution,
        at: Instant,
    ): Order {
        if (status != OrderStatus.UNKNOWN) throw IllegalOrderTransition(id, status, "resolve")
        return when (resolution) {
            is Resolution.Filled -> {
                require(resolution.fill.orderId == id && resolution.fill.quantity == quantity) { "whole fill only" }
                copy(status = OrderStatus.FILLED, updatedAt = resolution.fill.at, fill = resolution.fill)
            }
            Resolution.StillOpen -> copy(status = OrderStatus.SUBMITTED, updatedAt = at)
            is Resolution.Cancelled -> copy(status = OrderStatus.CANCELLED, updatedAt = at, reason = resolution.reason)
            is Resolution.Rejected -> copy(status = OrderStatus.REJECTED, updatedAt = at, reason = resolution.reason)
        }
    }

    private fun move(
        to: OrderStatus,
        at: Instant,
        from: Set<OrderStatus>,
        reason: String? = this.reason,
    ): Order {
        if (status !in from) throw IllegalOrderTransition(id, status, to.name)
        return copy(status = to, updatedAt = at, reason = reason)
    }

    companion object {
        fun create(
            intent: OrderIntent,
            id: OrderId,
            limitsState: LimitsState,
            at: Instant,
            mode: TradingMode = TradingMode.PAPER,
        ): Order =
            Order(
                id = id,
                mode = mode,
                kind = intent.kind,
                ruleId = intent.ruleId,
                symbol = intent.symbol,
                market = intent.market,
                side = intent.side,
                quantity = intent.quantity,
                limitPrice = intent.limitPrice,
                lastPriceAtDecision = intent.lastPrice,
                protects = intent.protects,
                inputSnapshot = intent.snapshot,
                limitsState = limitsState,
                status = OrderStatus.CREATED,
                createdAt = at,
                updatedAt = at,
            )
    }
}
