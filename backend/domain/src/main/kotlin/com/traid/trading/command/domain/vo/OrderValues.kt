package com.traid.trading.command.domain.vo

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
