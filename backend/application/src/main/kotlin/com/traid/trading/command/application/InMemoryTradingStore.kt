package com.traid.trading.command.application

import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.ClosedTrade
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.PendingFxSettlement
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.repository.ClosedTradeRepository
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.vo.FxSettled
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import java.time.Instant
import java.time.LocalDate

class InMemoryTradingStore {
    val orders = InMemoryOrders()
    val positions = InMemoryPositions()
    val pendingFx = InMemoryPendingFx()
    val ledgers = InMemoryLedgers()
    val trades = InMemoryTrades()
    val status = InMemoryEngineStatus()
}

class InMemoryOrders : OrderRepository {
    private val map = LinkedHashMap<OrderId, Order>()

    override fun save(order: Order) {
        map[order.id] = order
    }

    override fun find(id: OrderId): Order? = map[id]

    override fun findByStatus(statuses: Set<OrderStatus>): List<Order> = map.values.filter { it.status in statuses }

    override fun findByStatus(
        book: PaperBook,
        statuses: Set<OrderStatus>,
    ): List<Order> = findByStatus(statuses).filter { it.book == book }

    override fun findCreatedSince(from: Instant): List<Order> = map.values.filter { !it.createdAt.isBefore(from) }

    override fun findCreatedSince(
        book: PaperBook,
        from: Instant,
    ): List<Order> = findCreatedSince(from).filter { it.book == book }

    fun all(): List<Order> = map.values.toList()
}

class InMemoryPositions : PositionRepository {
    private val map = LinkedHashMap<Pair<PaperBook, Symbol>, Position>()

    override fun findAll(): List<Position> = map.values.toList()

    override fun findAll(book: PaperBook): List<Position> = map.values.filter { it.book == book }

    override fun find(
        book: PaperBook,
        symbol: Symbol,
    ): Position? = map[book to symbol]

    override fun save(position: Position) {
        map[position.book to position.symbol] = position
    }

    override fun delete(
        book: PaperBook,
        symbol: Symbol,
    ) {
        map.remove(book to symbol)
    }
}

class InMemoryPendingFx : PendingFxRepository {
    private val map = LinkedHashMap<OrderId, PendingFxSettlement>()
    val settled = mutableListOf<FxSettled>()

    override fun save(pending: PendingFxSettlement) {
        check(pending.orderId !in map) { "pending settlement for ${pending.orderId} already exists" }
        map[pending.orderId] = pending
    }

    override fun findAll(): List<PendingFxSettlement> = map.values.toList()

    override fun take(orderId: OrderId): Boolean = map.remove(orderId) != null

    override fun recordSettled(settled: FxSettled) {
        this.settled += settled
    }
}

class InMemoryLedgers : DailyLedgerRepository {
    private val map = LinkedHashMap<Pair<PaperBook, LocalDate>, DailyLedger>()

    override fun get(
        book: PaperBook,
        date: LocalDate,
    ): DailyLedger = map[book to date] ?: DailyLedger(book, date)

    override fun save(ledger: DailyLedger) {
        map[ledger.book to ledger.date] = ledger
    }

    fun all(): List<DailyLedger> = map.values.toList()
}

class InMemoryTrades : ClosedTradeRepository {
    private val list = mutableListOf<ClosedTrade>()

    override fun save(trade: ClosedTrade) {
        list += trade
    }

    override fun findAll(book: PaperBook): List<ClosedTrade> = list.filter { it.book == book }
}

class InMemoryEngineStatus : EngineStatusStore {
    private var current: EngineStatus? = null

    override fun save(status: EngineStatus) {
        current = status
    }

    override fun find(): EngineStatus? = current
}
