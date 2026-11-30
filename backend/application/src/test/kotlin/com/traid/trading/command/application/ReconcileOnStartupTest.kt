package com.traid.trading.command.application

import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReconcileOnStartupTest {
    private fun startup(rig: Rig) = ReconcileOnStartup(rig.paper, rig.store.orders, rig.store.positions).run()

    @Test
    fun cleanWhenBrokerAndStoreAgree() {
        val rig = Rig()
        rig.enter()
        val r = startup(rig)
        assertTrue(r.clean, "${r.mismatches}")
    }

    @Test
    fun reportsPositionOnlyInStore() {
        val rig = Rig()
        rig.store.positions.save(
            Position(
                SAMSUNG,
                com.traid.common.Market.KR,
                3,
                bd("100"),
                bd("0"),
                Instant.EPOCH,
                "r",
                com.traid.trading.command.domain.vo
                    .OrderId("e"),
            ),
        )
        assertEquals(listOf(Mismatch.PositionOnlyInStore(SAMSUNG, 3)), startup(rig).mismatches)
    }

    @Test
    fun reportsPositionOnlyAtBrokerAndQuantityDifference() {
        val rig = Rig()
        rig.enter()
        rig.store.positions.save(
            rig.store.positions
                .find(SAMSUNG)!!
                .let { it.copy(quantity = 1) },
        )
        assertEquals(listOf(Mismatch.PositionQuantity(SAMSUNG, 1, 2830)), startup(rig).mismatches)
        rig.store.positions.delete(SAMSUNG)
        assertEquals(listOf(Mismatch.PositionOnlyAtBroker(SAMSUNG, 2830)), startup(rig).mismatches)
    }

    @Test
    fun reportsOrdersOnlyAtBrokerAndMissingAtBroker() {
        val rig = Rig()
        rig.price("110")
        rig.paper.submit(
            BrokerOrderRequest(
                com.traid.trading.command.domain.vo
                    .OrderId("ghost"),
                SAMSUNG,
                com.traid.common.Market.KR,
                com.traid.trading.command.domain.vo.Side.BUY,
                1,
                bd("100"),
                com.traid.trading.command.domain.vo.OrderKind.ENTRY,
            ),
        )
        assertEquals(
            listOf(
                Mismatch.OrderOnlyAtBroker(
                    com.traid.trading.command.domain.vo
                        .OrderId("ghost"),
                ),
            ),
            startup(rig).mismatches,
        )
    }

    @Test
    fun reportsUnknownAndLostOrders() {
        val rig = Rig()
        rig.price("106")
        rig.judge()
        rig.broker.mode = SpyMode.TIMEOUT_LOST
        rig.cycle.run()
        val id =
            rig.store.orders
                .all()
                .single()
                .id
        val mismatches = startup(rig).mismatches
        assertTrue(Mismatch.UnknownOrder(id) in mismatches)
        assertTrue(mismatches.any { it is Mismatch.OrderMissingAtBroker && it.orderId == id })
        assertEquals(1, rig.broker.submits.size) // 보고만 하고 다시 내지 않는다
        assertEquals(Symbol("005930"), SAMSUNG)
    }
}
