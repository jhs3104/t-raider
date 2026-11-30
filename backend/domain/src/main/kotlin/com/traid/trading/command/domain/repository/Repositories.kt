package com.traid.trading.command.domain.repository

import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.ClosedTrade
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderStatus
import java.time.Instant
import java.time.LocalDate

interface OrderRepository {
    fun save(order: Order)

    fun find(id: OrderId): Order?

    fun findByStatus(statuses: Set<OrderStatus>): List<Order>

    /** createdAt이 [from] 이상인 주문, 만든 순서대로. */
    fun findCreatedSince(from: Instant): List<Order>
}

interface PositionRepository {
    fun findAll(): List<Position>

    fun find(symbol: Symbol): Position?

    fun save(position: Position)

    fun delete(symbol: Symbol)
}

interface DailyLedgerRepository {
    /** 그날 기록이 없으면 빈 장부. */
    fun get(date: LocalDate): DailyLedger

    fun save(ledger: DailyLedger)
}

interface ClosedTradeRepository {
    fun save(trade: ClosedTrade)

    fun findAll(): List<ClosedTrade>
}
