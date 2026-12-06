package com.traid.trading.command.domain.repository

import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.ClosedTrade
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import java.time.Instant
import java.time.LocalDate

/** 장부를 받지 않는 조회는 두 장부를 모두 돌려준다(비상 정지의 취소, 대사처럼 장부와 상관없이 하는 일에만 쓴다). */
interface OrderRepository {
    fun save(order: Order)

    fun find(id: OrderId): Order?

    fun findByStatus(statuses: Set<OrderStatus>): List<Order>

    fun findByStatus(
        book: PaperBook,
        statuses: Set<OrderStatus>,
    ): List<Order>

    fun findCreatedSince(from: Instant): List<Order>

    fun findCreatedSince(
        book: PaperBook,
        from: Instant,
    ): List<Order>
}

interface PositionRepository {
    /** 두 장부의 보유 종목을 모두 돌려준다. */
    fun findAll(): List<Position>

    fun findAll(book: PaperBook): List<Position>

    fun find(
        book: PaperBook,
        symbol: Symbol,
    ): Position?

    fun save(position: Position)

    fun delete(
        book: PaperBook,
        symbol: Symbol,
    )
}

interface DailyLedgerRepository {
    fun get(
        book: PaperBook,
        date: LocalDate,
    ): DailyLedger

    fun save(ledger: DailyLedger)
}

interface ClosedTradeRepository {
    fun save(trade: ClosedTrade)

    fun findAll(book: PaperBook): List<ClosedTrade>
}
