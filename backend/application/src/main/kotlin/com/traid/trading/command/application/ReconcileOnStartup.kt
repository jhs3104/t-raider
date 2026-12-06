package com.traid.trading.command.application

import com.traid.common.Symbol
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook

sealed interface Mismatch {
    data class PositionQuantity(
        val book: PaperBook,
        val symbol: Symbol,
        val stored: Int,
        val broker: Int,
    ) : Mismatch

    data class PositionOnlyAtBroker(
        val book: PaperBook,
        val symbol: Symbol,
        val quantity: Int,
    ) : Mismatch

    data class PositionOnlyInStore(
        val book: PaperBook,
        val symbol: Symbol,
        val quantity: Int,
    ) : Mismatch

    data class OrderOnlyAtBroker(
        val orderId: OrderId,
    ) : Mismatch

    data class OrderMissingAtBroker(
        val orderId: OrderId,
        val storedStatus: OrderStatus,
    ) : Mismatch

    data class UnknownOrder(
        val orderId: OrderId,
    ) : Mismatch
}

data class ReconciliationReport(
    val mismatches: List<Mismatch>,
) {
    val clean: Boolean get() = mismatches.isEmpty()
}

/** 저장소를 믿지 않고 차이를 보고만 한다. 고치지 않는다. */
class ReconcileOnStartup(
    private val broker: Broker,
    private val orders: OrderRepository,
    private val positions: PositionRepository,
) {
    fun run(): ReconciliationReport {
        val found = mutableListOf<Mismatch>()
        // 같은 종목이 두 장부에 있을 수 있어서 장부와 종목을 함께 견준다.
        val stored = positions.findAll().associateBy { it.book to it.symbol }
        val remote = broker.positions().associateBy { it.book to it.symbol }
        for (key in (stored.keys + remote.keys).sortedWith(compareBy({ it.first }, { it.second.value }))) {
            val (book, symbol) = key
            val s = stored[key]
            val r = remote[key]
            when {
                s != null && r == null -> found += Mismatch.PositionOnlyInStore(book, symbol, s.quantity)
                s == null && r != null -> found += Mismatch.PositionOnlyAtBroker(book, symbol, r.quantity)
                s != null && r != null && s.quantity != r.quantity ->
                    found +=
                        Mismatch.PositionQuantity(book, symbol, s.quantity, r.quantity)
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
