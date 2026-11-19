package com.traid.trading.command.application

import com.traid.trading.command.domain.ClosedTradeRepository
import com.traid.trading.command.domain.DailyLedger
import com.traid.trading.command.domain.DailyLedgerRepository
import com.traid.trading.command.domain.Fill
import com.traid.trading.command.domain.FillRepository
import com.traid.trading.command.domain.Order
import com.traid.trading.command.domain.OrderRepository
import com.traid.trading.command.domain.OrderStatus
import com.traid.trading.command.domain.PositionBook
import com.traid.trading.command.domain.PositionRepository
import com.traid.trading.command.domain.Resolution
import com.traid.trading.command.domain.Side
import org.slf4j.LoggerFactory
import java.time.Clock

/**
 * 증권사가 알려준 체결을 주문, 체결, 보유 종목, 하루 장부에 반영한다. 멱등이다.
 * 포지션이 닫히면 그 종목에 남은 매도 쪽 주문(보호 주문 또는 청산 주문)을 취소한다.
 */
class FillProcessor(
    private val broker: Broker,
    private val orders: OrderRepository,
    private val fills: FillRepository,
    private val positions: PositionRepository,
    private val ledgers: DailyLedgerRepository,
    private val trades: ClosedTradeRepository,
    private val quotes: QuoteSource,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(FillProcessor::class.java)

    /** 새로 반영했으면 true. 이미 반영했거나 모르는 주문이면 false. */
    fun apply(brokerFill: BrokerFill): Boolean {
        val order = orders.find(brokerFill.orderId)
        if (order == null) {
            log.warn("fill {} for unknown order {} ignored", brokerFill.fillId, brokerFill.orderId)
            return false
        }
        if (order.status == OrderStatus.FILLED) return false
        if (order.status.terminal) {
            log.warn("fill {} for {} order {} ignored", brokerFill.fillId, order.status, order.id)
            return false
        }
        val fill = brokerFill.toDomain()
        val filled =
            if (order.status == OrderStatus.UNKNOWN) {
                order.resolve(Resolution.Filled(fill), clock.instant())
            } else {
                order.fill(fill)
            }
        orders.save(filled)
        fills.save(fill)

        val fx = if (fill.market == com.traid.common.Market.US) quotes.usdKrw() else java.math.BigDecimal.ONE
        val change = PositionBook.apply(positions.find(fill.symbol), filled, fill, fx)
        val next = change.position
        if (next != null) positions.save(next) else positions.delete(fill.symbol)
        change.closedTrade?.let(trades::save)

        val ledger = ledgers.get(DailyLedger.dateOf(fill.at))
        ledgers.save(ledger.withFill(change.realizedNative.multiply(fx), fill.fee.multiply(fx)))

        if (fill.side == Side.SELL && next == null) cancelOtherSells(filled)
        return true
    }

    /** 포지션이 닫혔다. 같은 종목에 살아 있는 다른 매도 주문(짝 보호 주문 또는 청산 주문)을 취소한다. */
    private fun cancelOtherSells(closing: Order) {
        orders
            .findByStatus(setOf(OrderStatus.SUBMITTED, OrderStatus.UNKNOWN))
            .filter { it.symbol == closing.symbol && it.side == Side.SELL && it.id != closing.id }
            .forEach { other ->
                // UNKNOWN은 대사로만 푼다. 취소 요청은 보내되 상태는 대사가 정한다.
                val result = runCatching { broker.cancel(other.id) }.getOrNull()
                if (result == BrokerCancelResult.Cancelled && other.status == OrderStatus.SUBMITTED) {
                    orders.save(other.cancel(clock.instant(), "position closed by ${closing.id}"))
                }
            }
    }

    private fun BrokerFill.toDomain() = Fill(fillId, orderId, symbol, market, side, quantity, price, fee, at, optimistic)
}
