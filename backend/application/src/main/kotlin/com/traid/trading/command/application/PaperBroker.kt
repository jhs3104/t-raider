package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.CostAssumptions
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.Side
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Clock
import java.time.Instant

/**
 * 모의 주문 구현. 실제로 어디에도 보내지 않고 시세로 체결을 흉내 낸다.
 * - 지정가 매수는 마지막 가격이 지정가 이하일 때, 매도는 이상일 때 체결한다. 체결가는 마지막 가격.
 * - 전량 체결만 한다. 일부 체결과 대기열이 없어서 실제보다 낙관적이고, 체결마다 optimistic을 표시한다.
 * - 보호 주문(PROTECTIVE)은 마지막 가격이 발동 가격 이하가 되면 체결한다.
 * - 비용 가정을 체결마다 절반씩 수수료로 붙인다.
 */
class PaperBroker(
    private val quotes: QuoteSource,
    private val costs: CostAssumptions,
    private val clock: Clock,
    /** 있으면 바뀔 때마다 저장하고 시작할 때 읽어 온다. 재시작해도 미체결 주문과 보유 종목이 남는다. */
    private val store: PaperBrokerStore? = null,
    /** 체결 하나가 바꾸는 주문과 보유 종목 저장을 한 트랜잭션으로 묶는다. 메모리 구현은 필요 없다. */
    private val tx: TransactionRunner = TransactionRunner.PassThrough,
    /** 장이 열려 있을 때만 체결한다. 기본은 늘 열림(테스트용). */
    private val sessionOpen: (Market, Instant) -> Boolean = { _, _ -> true },
) : Broker {
    private class Entry(
        val request: BrokerOrderRequest,
        var status: BrokerOrderStatus,
        var fill: BrokerFill? = null,
        var reason: String? = null,
    )

    private val entries = LinkedHashMap<OrderId, Entry>()
    private val held = LinkedHashMap<Symbol, BrokerPosition>()
    private var fillSeq = 0

    init {
        store?.load()?.let { snap ->
            for (e in snap.entries) entries[e.request.orderId] = Entry(e.request, e.status, e.fill, e.reason)
            for (p in snap.positions) held[p.symbol] = p
            fillSeq = snap.fillSeq
        }
    }

    private fun persist(e: Entry) {
        store?.saveEntry(PaperEntrySnapshot(e.request, e.status, e.fill, e.reason))
    }

    private fun persistPositions() {
        store?.savePositions(held.values.toList(), fillSeq)
    }

    override fun submit(request: BrokerOrderRequest): BrokerSubmitResult {
        entries[request.orderId]?.let { existing ->
            return if (existing.status == BrokerOrderStatus.REJECTED) {
                BrokerSubmitResult.Rejected(existing.reason ?: "rejected")
            } else {
                BrokerSubmitResult.Accepted
            }
        }
        val invalid =
            when {
                request.quantity < 1 -> "quantity"
                request.limitPrice.signum() <= 0 -> "limit price"
                request.kind == OrderKind.PROTECTIVE && request.side != Side.SELL -> "protective order must sell"
                request.side == Side.SELL && (held[request.symbol]?.quantity ?: 0) < request.quantity -> "sell exceeds position"
                else -> null
            }
        if (invalid != null) {
            entries[request.orderId] = Entry(request, BrokerOrderStatus.REJECTED, reason = invalid).also(::persist)
            return BrokerSubmitResult.Rejected(invalid)
        }
        entries[request.orderId] = Entry(request, BrokerOrderStatus.OPEN).also(::persist)
        return BrokerSubmitResult.Accepted
    }

    override fun cancel(orderId: OrderId): BrokerCancelResult {
        val e = entries[orderId] ?: return BrokerCancelResult.NotCancellable("unknown order")
        if (e.status != BrokerOrderStatus.OPEN) return BrokerCancelResult.NotCancellable("order is ${e.status}")
        e.status = BrokerOrderStatus.CANCELLED
        persist(e)
        return BrokerCancelResult.Cancelled
    }

    override fun openOrders(): List<BrokerOrderState> = entries.values.filter { it.status == BrokerOrderStatus.OPEN }.map(::state)

    override fun positions(): List<BrokerPosition> = held.values.filter { it.quantity > 0 }

    override fun find(orderId: OrderId): BrokerLookup = entries[orderId]?.let { BrokerLookup.Found(state(it)) } ?: BrokerLookup.NotFound

    override fun pollFills(): List<BrokerFill> {
        val now = clock.instant()
        val out = mutableListOf<BrokerFill>()
        for (e in entries.values.toList()) {
            if (e.status != BrokerOrderStatus.OPEN) continue
            val r = e.request
            if (!sessionOpen(r.market, now)) continue
            val last = quotes.lastPrice(r.symbol, r.market)?.price ?: continue
            val triggered =
                when {
                    r.kind == OrderKind.PROTECTIVE -> last <= r.limitPrice
                    r.side == Side.BUY -> last <= r.limitPrice
                    else -> last >= r.limitPrice
                }
            if (!triggered) continue
            if (r.side == Side.SELL && (held[r.symbol]?.quantity ?: 0) < r.quantity) {
                // 다른 매도가 먼저 체결되어 팔 수량이 없다. 이중 매도는 하지 않는다.
                e.status = BrokerOrderStatus.CANCELLED
                e.reason = "no position left to sell"
                persist(e)
                continue
            }
            val fee =
                last
                    .multiply(BigDecimal(r.quantity))
                    .multiply(costs.perSidePct(r.market))
                    .divide(BigDecimal(100), MathContext.DECIMAL64)
                    .setScale(4, RoundingMode.HALF_UP)
            val fill =
                BrokerFill(
                    fillId = "paper-fill-${++fillSeq}",
                    orderId = r.orderId,
                    symbol = r.symbol,
                    market = r.market,
                    side = r.side,
                    quantity = r.quantity,
                    price = last,
                    fee = fee,
                    at = now,
                    optimistic = true,
                )
            e.status = BrokerOrderStatus.FILLED
            e.fill = fill
            applyToPosition(fill)
            tx.inTransaction {
                persist(e)
                persistPositions()
            }
            out += fill
        }
        return out
    }

    private fun applyToPosition(fill: BrokerFill) {
        val cur = held[fill.symbol]
        if (fill.side == Side.BUY) {
            val qty = (cur?.quantity ?: 0) + fill.quantity
            val cost =
                (cur?.avgPrice ?: BigDecimal.ZERO)
                    .multiply(BigDecimal(cur?.quantity ?: 0))
                    .add(fill.price.multiply(BigDecimal(fill.quantity)))
            held[fill.symbol] = BrokerPosition(fill.symbol, fill.market, qty, cost.divide(BigDecimal(qty), MathContext.DECIMAL64))
        } else if (cur != null) {
            val qty = cur.quantity - fill.quantity
            if (qty <= 0) held.remove(fill.symbol) else held[fill.symbol] = cur.copy(quantity = qty)
        }
    }

    private fun state(e: Entry): BrokerOrderState =
        BrokerOrderState(
            orderId = e.request.orderId,
            symbol = e.request.symbol,
            market = e.request.market,
            side = e.request.side,
            kind = e.request.kind,
            quantity = e.request.quantity,
            limitPrice = e.request.limitPrice,
            status = e.status,
            fill = e.fill,
            reason = e.reason,
        )
}

/** 모의 증권사가 들고 있는 주문 하나. */
data class PaperEntrySnapshot(
    val request: BrokerOrderRequest,
    val status: BrokerOrderStatus,
    val fill: BrokerFill?,
    val reason: String?,
)

data class PaperBrokerSnapshot(
    val entries: List<PaperEntrySnapshot>,
    val positions: List<BrokerPosition>,
    val fillSeq: Int,
)

/** 모의 증권사 상태 저장소. 구현은 infra가 DB로 한다. */
interface PaperBrokerStore {
    fun load(): PaperBrokerSnapshot?

    fun saveEntry(entry: PaperEntrySnapshot)

    /** 보유 종목 전체와 체결 번호를 통째로 바꾼다. */
    fun savePositions(
        positions: List<BrokerPosition>,
        fillSeq: Int,
    )
}
