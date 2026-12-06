package com.traid.trading.command.domain.entity

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.service.LimitCheckService
import com.traid.trading.command.domain.vo.Fill
import com.traid.trading.command.domain.vo.IllegalOrderTransition
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.Resolution
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingMode
import com.traid.trading.command.domain.vo.UnsettledFx
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class OrderTest {
    private val t0 = Instant.parse("2026-11-19T01:00:00Z")
    private val t1 = t0.plusSeconds(5)
    private val sym = Symbol("005930")

    private val intent =
        OrderIntent(
            PaperBook.RULES,
            "entry.judgment_sma",
            OrderKind.ENTRY,
            sym,
            Market.KR,
            Side.BUY,
            5,
            BigDecimal("10000"),
            BigDecimal("10000"),
            BigDecimal("50000"),
            InputSnapshot(t0, mapOf("probability" to "0.9"), listOf("j1")),
        )
    private val state =
        LimitCheckService.stateOf(
            intent,
            Portfolio(PaperBook.RULES),
            DailyLedger(PaperBook.RULES, LocalDate.of(2026, 11, 19)),
            TradingLimits(),
            java.math.BigDecimal.ONE,
            UnsettledFx.NONE,
        )

    private fun created() = Order.create(intent, OrderId("o1"), state, t0)

    private fun fill(
        order: Order,
        qty: Int = order.quantity,
    ) = Fill("f1", order.id, sym, Market.KR, Side.BUY, qty, BigDecimal("10000"), BigDecimal("75"), t1, optimistic = true)

    @Test
    fun createdOrderKeepsModeRuleSnapshotAndLimitsState() {
        val o = created()
        assertEquals(TradingMode.PAPER, o.mode)
        assertEquals("entry.judgment_sma", o.ruleId)
        assertEquals(listOf("j1"), o.inputSnapshot.judgmentIds)
        assertEquals(state, o.limitsState)
        assertEquals(OrderStatus.CREATED, o.status)
        assertEquals(OrderId("o1"), o.id)
    }

    @Test
    fun happyPathFill() {
        val o = created().submit(t0)
        assertEquals(OrderStatus.SUBMITTED, o.status)
        val f = o.fill(fill(o))
        assertEquals(OrderStatus.FILLED, f.status)
        assertNotNull(f.fill)
        assertEquals(true, f.fill?.optimistic)
    }

    @Test
    fun cancelAndRejectFromSubmitted() {
        assertEquals(OrderStatus.CANCELLED, created().submit(t0).cancel(t1, "x").status)
        assertEquals(OrderStatus.REJECTED, created().submit(t0).reject(t1, "x").status)
        assertEquals(OrderStatus.REJECTED, created().reject(t1, "limit").status)
    }

    @Test
    fun submittedCanBecomeUnknown() {
        assertEquals(OrderStatus.UNKNOWN, created().submit(t0).markUnknown(t1, "timeout").status)
    }

    @Test
    fun illegalTransitionsThrow() {
        assertFailsWith<IllegalOrderTransition> { created().fill(fill(created())) }
        assertFailsWith<IllegalOrderTransition> { created().markUnknown(t1, "x") }
        assertFailsWith<IllegalOrderTransition> { created().submit(t0).submit(t1) }
        val filled = created().submit(t0).let { it.fill(fill(it)) }
        assertFailsWith<IllegalOrderTransition> { filled.cancel(t1, "x") }
        assertFailsWith<IllegalOrderTransition> { filled.reject(t1, "x") }
        assertFailsWith<IllegalOrderTransition> { filled.submit(t1) }
        assertFailsWith<IllegalOrderTransition> { filled.markUnknown(t1, "x") }
        val cancelled = created().reject(t1, "x")
        assertFailsWith<IllegalOrderTransition> { cancelled.submit(t1) }
        assertFailsWith<IllegalOrderTransition> { cancelled.fill(fill(cancelled)) }
    }

    @Test
    fun unknownIsResolvedOnlyByReconciliation() {
        val u = created().submit(t0).markUnknown(t1, "timeout")
        assertFailsWith<IllegalOrderTransition> { u.submit(t1) }
        assertFailsWith<IllegalOrderTransition> { u.fill(fill(u)) }
        assertFailsWith<IllegalOrderTransition> { u.cancel(t1, "x") }
        assertFailsWith<IllegalOrderTransition> { u.reject(t1, "x") }
        assertFailsWith<IllegalOrderTransition> { u.markUnknown(t1, "x") }
    }

    @Test
    fun reconciliationResolvesUnknownEveryWay() {
        val u = created().submit(t0).markUnknown(t1, "timeout")
        assertEquals(OrderStatus.FILLED, u.resolve(Resolution.Filled(fill(u)), t1).status)
        assertEquals(OrderStatus.SUBMITTED, u.resolve(Resolution.StillOpen, t1).status)
        assertEquals(OrderStatus.CANCELLED, u.resolve(Resolution.Cancelled("gone"), t1).status)
        assertEquals(OrderStatus.REJECTED, u.resolve(Resolution.Rejected("no"), t1).status)
    }

    @Test
    fun resolveOnlyWorksOnUnknown() {
        val o = created().submit(t0)
        assertFailsWith<IllegalOrderTransition> { o.resolve(Resolution.StillOpen, t1) }
    }

    @Test
    fun wholeFillOnly() {
        val o = created().submit(t0)
        assertFailsWith<IllegalArgumentException> { o.fill(fill(o, qty = 3)) }
    }

    @Test
    fun terminalAndOpenFlags() {
        assertEquals(true, OrderStatus.FILLED.terminal)
        assertEquals(true, OrderStatus.UNKNOWN.open)
        assertEquals(false, OrderStatus.UNKNOWN.terminal)
    }
}
