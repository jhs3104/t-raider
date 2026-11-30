package com.traid.trading.command.application

import com.traid.common.Symbol
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderStatus

sealed interface Mismatch {
    data class PositionQuantity(
        val symbol: Symbol,
        val stored: Int,
        val broker: Int,
    ) : Mismatch

    data class PositionOnlyAtBroker(
        val symbol: Symbol,
        val quantity: Int,
    ) : Mismatch

    data class PositionOnlyInStore(
        val symbol: Symbol,
        val quantity: Int,
    ) : Mismatch

    /** 증권사에 살아 있는데 저장소에는 살아 있는 주문이 없다. */
    data class OrderOnlyAtBroker(
        val orderId: OrderId,
    ) : Mismatch

    /** 저장소는 살아 있다고 하는데 증권사에는 없다. */
    data class OrderMissingAtBroker(
        val orderId: OrderId,
        val storedStatus: OrderStatus,
    ) : Mismatch

    /** 응답을 못 받은 주문. 순환의 대사가 풀기 전까지 남는다. */
    data class UnknownOrder(
        val orderId: OrderId,
    ) : Mismatch
}

data class ReconciliationReport(
    val mismatches: List<Mismatch>,
) {
    val clean: Boolean get() = mismatches.isEmpty()
}

/**
 * 시작할 때 증권사의 보유 종목·미체결 주문을 저장소와 맞춰 본다. 저장소를 믿지 않고 차이를 보고만 한다.
 * 고치는 일은 하지 않는다. 호출하는 쪽이 보고를 보고 순환을 시작할지 정한다.
 */
class ReconcileOnStartup(
    private val broker: Broker,
    private val orders: OrderRepository,
    private val positions: PositionRepository,
) {
    fun run(): ReconciliationReport {
        val found = mutableListOf<Mismatch>()
        val stored = positions.findAll().associateBy { it.symbol }
        val remote = broker.positions().associateBy { it.symbol }
        for (symbol in (stored.keys + remote.keys).sortedBy { it.value }) {
            val s = stored[symbol]
            val r = remote[symbol]
            when {
                s != null && r == null -> found += Mismatch.PositionOnlyInStore(symbol, s.quantity)
                s == null && r != null -> found += Mismatch.PositionOnlyAtBroker(symbol, r.quantity)
                s != null && r != null && s.quantity != r.quantity -> found += Mismatch.PositionQuantity(symbol, s.quantity, r.quantity)
            }
        }
        val storedOpen = orders.findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN)).associateBy { it.id }
        val remoteOpen = broker.openOrders().associateBy { it.orderId }
        for (id in remoteOpen.keys.filter { it !in storedOpen }.sortedBy { it.value }) found += Mismatch.OrderOnlyAtBroker(id)
        for (order in storedOpen.values.sortedBy { it.id.value }) {
            if (order.status == OrderStatus.UNKNOWN) found += Mismatch.UnknownOrder(order.id)
            if (order.id !in remoteOpen &&
                broker.find(order.id) == BrokerLookup.NotFound
            ) {
                found += Mismatch.OrderMissingAtBroker(order.id, order.status)
            }
        }
        return ReconciliationReport(found)
    }
}
