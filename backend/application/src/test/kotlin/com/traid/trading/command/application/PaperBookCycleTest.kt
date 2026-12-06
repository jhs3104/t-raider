package com.traid.trading.command.application

import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-0037 1단계: 순환은 RULES 장부만 규칙으로 사고판다. 보호 주문과 비상 정지는 두 장부에 걸린다. */
class PaperBookCycleTest {
    private fun Rig.orders(book: PaperBook) = store.orders.all().filter { it.book == book }

    @Test
    fun theCycleOpensPositionsOnlyInTheRulesBook() {
        val rig = Rig()
        rig.enter()
        assertTrue(
            rig.store.orders
                .all()
                .isNotEmpty(),
        )
        assertTrue(
            rig.store.orders
                .all()
                .all { it.book == PaperBook.RULES },
        )
        assertNotNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
        assertTrue(
            rig.store.positions
                .findAll(PaperBook.TEAM)
                .isEmpty(),
        )
        assertTrue(rig.paper.positions().all { it.book == PaperBook.RULES })
    }

    @Test
    fun aTeamPositionKeepsItsProtectiveOrderButTheRulesDoNotExitIt() {
        val rig = Rig()
        rig.enter()
        assertIs<SubmitOutcome.Sent>(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, qty = 3, limit = "106", last = "106")))
        rig.paper.pollFills().forEach { rig.fills.apply(it) }
        rig.cycle.run()
        val teamStop = rig.orders(PaperBook.TEAM).single { it.kind == OrderKind.PROTECTIVE }
        assertEquals(3, teamStop.quantity)
        assertEquals(OrderStatus.SUBMITTED, teamStop.status)

        rig.price("118")
        rig.cycle.run()
        rig.cycle.run()
        assertNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG), "the take-profit rule closes the RULES position")
        assertEquals(1, rig.orders(PaperBook.RULES).count { it.kind == OrderKind.EXIT })
        assertTrue(rig.orders(PaperBook.TEAM).none { it.kind == OrderKind.EXIT })
        assertEquals(3, assertNotNull(rig.store.positions.find(PaperBook.TEAM, SAMSUNG)).quantity)
        assertEquals(
            OrderStatus.SUBMITTED,
            rig.store.orders
                .find(teamStop.id)!!
                .status,
        )
    }

    @Test
    fun haltCancelsOpenOrdersOfBothBooks() {
        val rig = Rig()
        val rules = assertIs<SubmitOutcome.Sent>(rig.gateway.submit(rig.intent(book = PaperBook.RULES, limit = "9900", last = "10000")))
        val team = assertIs<SubmitOutcome.Sent>(rig.gateway.submit(rig.intent(book = PaperBook.TEAM, limit = "9900", last = "10000")))
        rig.killed = true
        rig.cycle.run()
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(rules.order.id)!!
                .status,
        )
        assertEquals(
            OrderStatus.CANCELLED,
            rig.store.orders
                .find(team.order.id)!!
                .status,
        )
    }
}
