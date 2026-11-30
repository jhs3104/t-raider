package com.traid.trading.command.application

import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.PendingFxSettlement
import com.traid.trading.command.domain.repository.ClosedTradeRepository
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.service.FxService
import com.traid.trading.command.domain.service.PositionBookService
import com.traid.trading.command.domain.vo.ClosedOutcome
import com.traid.trading.command.domain.vo.Fill
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.Resolution
import com.traid.trading.command.domain.vo.Side
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock

/**
 * 증권사가 알려준 체결을 주문, 체결, 보유 종목, 하루 장부에 반영한다. 멱등이다.
 * 포지션이 닫히면 그 종목에 남은 매도 쪽 주문(보호 주문 또는 청산 주문)을 취소한다.
 */
class FillProcessor(
    private val broker: Broker,
    private val orders: OrderRepository,
    private val positions: PositionRepository,
    private val ledgers: DailyLedgerRepository,
    private val trades: ClosedTradeRepository,
    private val quotes: QuoteSource,
    private val clock: Clock,
    /** 환율을 몰라서 원화로 확정하지 못한 체결을 미뤄 두는 곳. [FxSettler]가 환율을 받으면 확정한다. */
    private val pendingFx: PendingFxRepository,
    private val tx: TransactionRunner = TransactionRunner.PassThrough,
) {
    private val log = LoggerFactory.getLogger(FillProcessor::class.java)

    /** 새로 반영했으면 true. 이미 반영했거나 모르는 주문이면 false. */
    fun apply(brokerFill: BrokerFill): Boolean {
        val order = orders.find(brokerFill.orderId)
        if (order == null) {
            log.warn("fill {} for unknown order {} ignored", brokerFill.fillId, brokerFill.orderId)
            return false
        }
        // 같은 체결 ID는 한 번만 반영한다(멱등). 이미 FILLED면 어떤 체결로 채워졌든 다시 반영하지 않는다.
        if (order.status == OrderStatus.FILLED) return false
        if (order.status.terminal) {
            log.warn("fill {} for {} order {} ignored", brokerFill.fillId, order.status, order.id)
            return false
        }
        val fill = brokerFill.toDomain()
        // 저장하기 전에 환율과 보유 종목 변화를 먼저 계산한다. 계산이 실패하면 아무것도 바뀌지 않는다.
        // 환율을 전혀 모르면(미국 종목) 체결은 현지 통화로 기록하고 원화 금액만 미룬다: 보호 주문의 체결을 기록하지 못하면 안 된다.
        val fx: BigDecimal? = runCatching { FxService.rate(fill.market) { quotes.usdKrw() } }.getOrNull()
        val filled =
            if (order.status == OrderStatus.UNKNOWN) {
                order.resolve(Resolution.Filled(fill), clock.instant())
            } else {
                order.fill(fill)
            }
        val change = PositionBookService.apply(positions.find(fill.symbol), filled, fill, fx)
        val next = change.position
        val ledger = ledgers.get(DailyLedger.dateOf(fill.at))
        // 주문, 보유 종목, 하루 장부, 거래 기록은 한 번의 DB 트랜잭션으로 함께 바꾼다(ADR-0018). 중간에 죽으면 모두 되돌아간다.
        tx.inTransaction {
            orders.save(filled)
            if (next != null) positions.save(next) else positions.delete(fill.symbol)
            if (fx != null) {
                change.closedTrade?.let(trades::save)
                ledgers.save(ledger.withFill(FxService.toKrw(change.realizedNative, fx), FxService.toKrw(fill.fee, fx)))
            } else {
                log.warn("fill {} booked without an exchange rate; KRW amounts are pending", fill.fillId)
                pendingFx.save(
                    PendingFxSettlement(
                        filled.id,
                        fill.symbol,
                        fill.market,
                        fill.at,
                        change.realizedNative,
                        fill.fee,
                        (change.closed as? ClosedOutcome.Pending)?.trade,
                    ),
                )
            }
            if (fill.side == Side.SELL && next == null) cancelOtherSells(filled)
        }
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
