package com.traid.trading.command.application

import com.traid.common.Symbol
import com.traid.trading.command.domain.ClosedTrade
import com.traid.trading.command.domain.ClosedTradeRepository
import com.traid.trading.command.domain.DailyLedger
import com.traid.trading.command.domain.DailyLedgerRepository
import com.traid.trading.command.domain.Order
import com.traid.trading.command.domain.OrderId
import com.traid.trading.command.domain.OrderRepository
import com.traid.trading.command.domain.OrderStatus
import com.traid.trading.command.domain.PendingFxRepository
import com.traid.trading.command.domain.PendingFxSettlement
import com.traid.trading.command.domain.Position
import com.traid.trading.command.domain.PositionRepository
import java.time.Instant
import java.time.LocalDate

/** 백테스트와 테스트가 쓰는 메모리 저장소. 운영 저장소는 infra가 DB로 구현한다. */
class InMemoryTradingStore {
    val orders = InMemoryOrders()
    val positions = InMemoryPositions()
    val pendingFx = InMemoryPendingFx()
    val ledgers = InMemoryLedgers(pendingFx)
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

    override fun findCreatedSince(from: Instant): List<Order> = map.values.filter { !it.createdAt.isBefore(from) }

    fun all(): List<Order> = map.values.toList()
}

class InMemoryPositions : PositionRepository {
    private val map = LinkedHashMap<Symbol, Position>()

    override fun findAll(): List<Position> = map.values.toList()

    override fun find(symbol: Symbol): Position? = map[symbol]

    override fun save(position: Position) {
        map[position.symbol] = position
    }

    override fun delete(symbol: Symbol) {
        map.remove(symbol)
    }
}

class InMemoryPendingFx : PendingFxRepository {
    private val map = LinkedHashMap<String, PendingFxSettlement>()

    override fun save(pending: PendingFxSettlement) {
        map[pending.fillId] = pending
    }

    override fun findAll(): List<PendingFxSettlement> = map.values.toList()

    override fun delete(fillId: String) {
        map.remove(fillId)
    }
}

class InMemoryLedgers(
    private val pendingFx: PendingFxRepository = InMemoryPendingFx(),
) : DailyLedgerRepository {
    private val map = LinkedHashMap<LocalDate, DailyLedger>()

    override fun get(date: LocalDate): DailyLedger =
        (map[date] ?: DailyLedger(date)).copy(unsettledFxLoss = pendingFx.findAll().any { it.isLoss })

    override fun save(ledger: DailyLedger) {
        map[ledger.date] = ledger
    }

    fun all(): List<DailyLedger> = map.values.toList()
}

class InMemoryTrades : ClosedTradeRepository {
    private val list = mutableListOf<ClosedTrade>()

    override fun save(trade: ClosedTrade) {
        list += trade
    }

    override fun findAll(): List<ClosedTrade> = list.toList()
}

class InMemoryEngineStatus : EngineStatusStore {
    private var current: EngineStatus? = null

    override fun save(status: EngineStatus) {
        current = status
    }

    override fun find(): EngineStatus? = current
}
