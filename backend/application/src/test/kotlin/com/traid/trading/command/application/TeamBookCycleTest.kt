package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.service.TeamFenceService
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TeamAction
import com.traid.trading.command.domain.vo.TeamDecisionInput
import com.traid.trading.command.domain.vo.TeamRule
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingMode
import com.traid.trading.command.domain.vo.TradingScope
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-0037 3단계: 엔진은 팀 결정을 울타리에 거쳐 TEAM 장부로 주문한다. 주문은 모두 OrderGateway를 거친다. */
class TeamBookCycleTest {
    private val hynix = Symbol("000660")

    private fun teamRig(
        enabled: Boolean = true,
        limits: TradingLimits = TradingLimits(),
    ) = Rig(
        rules = RuleSet(version = "v1", primaryModel = "jev", scope = TradingScope.WATCHLIST, team = TeamRule(enabled = enabled)),
        limits = limits,
    ).also {
        it.watch += Instrument(hynix, Market.KR, "SK하이닉스")
        it.price("10000")
        it.price("20000", hynix)
    }

    private fun Rig.decide(
        action: TeamAction,
        symbol: Symbol = SAMSUNG,
        weight: String = "0.5",
        stop: String? = null,
        id: String = "d1",
        seq: Int = 1,
        ago: Duration = Duration.ofSeconds(60),
    ) {
        val at = clock.instant().minus(ago)
        teamDecisions +=
            TeamDecisionInput(
                id,
                "m1",
                seq,
                Market.KR,
                symbol,
                action,
                bd(weight),
                stop?.let(::bd),
                null,
                5,
                at,
                at.plus(Duration.ofHours(3)),
            )
    }

    private fun Rig.teamOrders() = store.orders.all().filter { it.book == PaperBook.TEAM }

    private fun Rig.teamSubmits(kind: OrderKind) = broker.submits.filter { it.book == PaperBook.TEAM && it.kind == kind }

    private fun Rig.teamPosition() = store.positions.find(PaperBook.TEAM, SAMSUNG)

    private fun Rig.today() = DailyLedger.dateOf(clock.instant())

    /** 팀 결정이 아니라 게이트로 직접 연 TEAM 보유 종목. 계획이 없어 최대 보유는 team.maxHoldingTradingDays다. */
    private fun Rig.openTeamPosition(qty: Int = 3) {
        assertTrue(gateway.submit(intent(book = PaperBook.TEAM, qty = qty, limit = "10000", last = "10000")) is SubmitOutcome.Sent)
        paper.pollFills().forEach { fills.apply(it) }
        assertNotNull(teamPosition())
    }

    private fun weekdaysAfter(
        start: LocalDate,
        n: Int,
    ): List<LocalDate> =
        generateSequence(start.plusDays(1)) { it.plusDays(1) }
            .filter { it.dayOfWeek.value in 1..5 }
            .take(n)
            .toList()

    private fun at(date: LocalDate): Instant = date.atTime(1, 0).toInstant(ZoneOffset.UTC)

    /** 2026-11-19 진입 뒤 [days]개 거래일의 종가를 더하고, 그다음 거래일 10:00 KST로 시계를 옮긴다. */
    private fun Rig.advanceTradingDays(
        days: Int,
        symbol: Symbol = SAMSUNG,
    ) {
        val entry = LocalDate.of(2026, 11, 19)
        val after = weekdaysAfter(entry, days + 1)
        quotes.closes[symbol] =
            quotes.closes[symbol].orEmpty().filter { it.date.isBefore(entry) } + after.dropLast(1).map { DailyClose(it, bd("10000")) }
        clock.now = at(after.last())
    }

    @Test
    fun aTeamBuyGoesThroughTheGatewayIntoTheTeamBookWithAProtectiveStop() {
        val rig = teamRig()
        rig.decide(TeamAction.BUY, stop = "9500")
        rig.cycle.run()
        val sent = rig.teamSubmits(OrderKind.ENTRY).single()
        assertEquals(24, sent.quantity, "0.5 x 500,000 KRW / 10,200")
        assertEquals(bd("10200"), sent.limitPrice)
        val order = rig.teamOrders().single()
        assertEquals(TeamFenceService.BUY, order.ruleId)
        assertEquals(OrderStatus.SUBMITTED, order.status)
        assertEquals("d1", order.inputSnapshot.values[PlanKeys.TEAM_DECISION_ID])
        assertEquals("m1", order.inputSnapshot.values[PlanKeys.TEAM_MEETING_ID])
        assertEquals("9500", order.inputSnapshot.values[PlanKeys.STOP_PRICE])

        rig.cycle.run()
        val p = assertNotNull(rig.teamPosition())
        assertEquals(24, p.quantity)
        assertEquals(ExitPolicy.LEVEL, p.exitPolicy)
        assertEquals(bd("9500"), p.stopPrice)
        assertEquals(20, p.maxHoldingTradingDays)
        assertNull(p.entryAtr, "no ATR, so no trailing stop")
        val stop = rig.teamOrders().single { it.kind == OrderKind.PROTECTIVE }
        assertEquals(bd("9500"), stop.limitPrice)
        assertEquals(24, stop.quantity)
        assertEquals(OrderStatus.SUBMITTED, stop.status)
        assertTrue(
            rig.store.orders
                .all()
                .none { it.book == PaperBook.RULES },
        )
        assertNull(rig.store.positions.find(PaperBook.RULES, SAMSUNG))
    }

    @Test
    fun theProtectiveStopIsSetAgainAtTheFillPrice() {
        val fellToward = teamRig()
        fellToward.decide(TeamAction.BUY, stop = "9500")
        fellToward.cycle.run()
        fellToward.price("9600")
        fellToward.cycle.run()
        val low = assertNotNull(fellToward.teamPosition())
        assertEquals(0, bd("9600").compareTo(low.avgCost))
        assertEquals(bd("9120"), low.stopPrice, "9500 is tighter than -2% of 9600, so -5%")
        assertTrue(low.stopPrice!! < low.avgCost)
        assertEquals(bd("9120"), fellToward.teamOrders().single { it.kind == OrderKind.PROTECTIVE }.limitPrice)
        assertEquals(
            "9500",
            fellToward
                .teamOrders()
                .single { it.kind == OrderKind.ENTRY }
                .inputSnapshot.values[PlanKeys.STOP_PRICE],
        )

        val rose = teamRig()
        rose.decide(TeamAction.BUY, stop = "9000")
        rose.cycle.run()
        rose.price("10200")
        rose.cycle.run()
        val high = assertNotNull(rose.teamPosition())
        assertEquals(bd("9690"), high.stopPrice, "9000 is wider than -10% of 10200, so -5%")
        assertEquals(bd("9690"), rose.teamOrders().single { it.kind == OrderKind.PROTECTIVE }.limitPrice)
    }

    @Test
    fun teamOrdersUseTheTeamBooksLimitsAndNotTheRulesBooks() {
        val rig = teamRig()
        rig.store.ledgers.save(DailyLedger(PaperBook.RULES, rig.today(), realizedPnlKrw = bd("-30000"), ordersSubmitted = 10))
        rig.decide(TeamAction.BUY)
        rig.cycle.run()
        assertEquals(1, rig.teamSubmits(OrderKind.ENTRY).size)
        assertEquals(
            1,
            rig.store.ledgers
                .get(PaperBook.TEAM, rig.today())
                .ordersSubmitted,
        )
        assertEquals(
            10,
            rig.store.ledgers
                .get(PaperBook.RULES, rig.today())
                .ordersSubmitted,
        )

        val full = teamRig()
        full.store.ledgers.save(DailyLedger(PaperBook.TEAM, full.today(), ordersSubmitted = 10))
        full.decide(TeamAction.BUY)
        val report = full.cycle.run()
        assertTrue(full.teamSubmits(OrderKind.ENTRY).isEmpty())
        val refused = full.teamOrders().single()
        assertEquals(OrderStatus.REJECTED, refused.status)
        assertTrue(refused.reason!!.startsWith("ORDER_COUNT"), refused.reason)
        assertEquals("REFUSED", report.intents.single { it.ruleId == TeamFenceService.BUY }.outcome)
        assertEquals(
            0,
            full.store.ledgers
                .get(PaperBook.RULES, full.today())
                .ordersSubmitted,
        )
    }

    @Test
    fun aDecisionReadByManyCyclesOrdersOnce() {
        val rig = teamRig()
        rig.decide(TeamAction.BUY)
        repeat(4) { rig.cycle.run() }
        assertEquals(4, rig.teamDecisionReads)
        assertEquals(1, rig.teamSubmits(OrderKind.ENTRY).size)
        assertEquals(1, rig.teamOrders().count { it.kind == OrderKind.ENTRY })

        // 게이트가 거절한 주문도 그 결정 항목을 쓴 것으로 친다.
        val refused = teamRig()
        refused.store.ledgers.save(DailyLedger(PaperBook.TEAM, refused.today(), ordersSubmitted = 10))
        refused.decide(TeamAction.BUY)
        repeat(3) { refused.cycle.run() }
        assertEquals(1, refused.teamOrders().size)
    }

    @Test
    fun aDisabledTeamReadsNoDecisionsButTeamPositionsKeepTheirStopAndMaxHolding() {
        val rig = teamRig(enabled = false)
        rig.openTeamPosition(qty = 3)
        rig.decide(TeamAction.BUY, hynix)
        rig.decide(TeamAction.SELL, id = "d2")
        rig.cycle.run()
        assertEquals(0, rig.teamDecisionReads)
        assertEquals(OrderStatus.SUBMITTED, rig.teamOrders().single { it.kind == OrderKind.PROTECTIVE }.status)
        assertTrue(rig.teamOrders().none { it.kind == OrderKind.EXIT })

        rig.advanceTradingDays(18)
        rig.cycle.run()
        assertTrue(rig.teamOrders().none { it.kind == OrderKind.EXIT }, "19 trading days held")

        rig.advanceTradingDays(19)
        rig.cycle.run()
        val exit = rig.teamOrders().single { it.kind == OrderKind.EXIT }
        assertEquals(TeamFenceService.MAX_HOLDING, exit.ruleId)
        assertEquals(3, exit.quantity)
        assertEquals(OrderStatus.SUBMITTED, exit.status)
        assertEquals(0, rig.teamDecisionReads)
        assertTrue(rig.teamOrders().none { it.ruleId == TeamFenceService.BUY || it.ruleId == TeamFenceService.SELL })
    }

    @Test
    fun pausedEntriesBlockTeamBuysButNotSellsAndTheBlockedBuyIsTriedAgainLater() {
        val rig = teamRig()
        rig.openTeamPosition(qty = 3)
        rig.killed = true
        rig.pauseOnly = true
        rig.decide(TeamAction.SELL, id = "d1")
        rig.decide(TeamAction.BUY, hynix, id = "d2")
        val report = rig.cycle.run()
        assertEquals(1, rig.teamDecisionReads)
        val sell = rig.teamSubmits(OrderKind.EXIT).single()
        assertEquals(SAMSUNG, sell.symbol)
        assertEquals(Side.SELL, sell.side)
        assertEquals(3, sell.quantity)
        assertTrue(rig.teamOrders().none { it.symbol == hynix }, "a blocked buy leaves no order behind")
        val team = assertNotNull(report.selection?.paths?.single { it.id == "team" })
        assertEquals(1, team.rejections[StatusReason.ENTRIES_BLOCKED])

        rig.killed = false
        rig.pauseOnly = false
        rig.cycle.run()
        val buy = rig.teamSubmits(OrderKind.ENTRY).single { it.symbol == hynix }
        assertEquals(12, buy.quantity, "0.5 x 500,000 KRW / 20,400")
    }

    @Test
    fun aClosedEntryGateBlocksTeamBuysButStillExtendsHolds() {
        val rig = teamRig()
        rig.openTeamPosition(qty = 3)
        rig.advanceTradingDays(3)
        rig.entryGateReason = "model check gate"
        rig.decide(TeamAction.HOLD, id = "d1")
        rig.decide(TeamAction.BUY, hynix, id = "d2")
        rig.cycle.run()
        assertEquals(24, assertNotNull(rig.teamPosition()).maxHoldingTradingDays, "4 trading days held + 20")
        assertTrue(rig.teamOrders().none { it.symbol == hynix })

        rig.entryGateReason = null
        rig.cycle.run()
        assertEquals(1, rig.teamSubmits(OrderKind.ENTRY).count { it.symbol == hynix })
        assertEquals(24, assertNotNull(rig.teamPosition()).maxHoldingTradingDays)
    }

    @Test
    fun haltPlacesNoTeamOrders() {
        val rig = teamRig()
        rig.killed = true
        rig.decide(TeamAction.BUY)
        repeat(2) { rig.cycle.run() }
        assertTrue(rig.broker.submits.isEmpty())
        assertTrue(
            rig.store.orders
                .all()
                .isEmpty(),
        )
        assertEquals(0, rig.teamDecisionReads)
    }

    @Test
    fun trailingStopsAreRaisedOnlyForTheRulesBook() {
        val rig = teamRig(enabled = false)
        val opened = at(LocalDate.of(2026, 11, 10))

        fun levelPosition(
            book: PaperBook,
            symbol: Symbol,
        ) = Position(
            book,
            symbol,
            Market.KR,
            3,
            bd("10000"),
            bd("10"),
            opened,
            "entry.x",
            OrderId("o-$book"),
            exitPolicy = ExitPolicy.LEVEL,
            stopPrice = bd("9500"),
            entryAtr = bd("100"),
            highestClose = bd("10000"),
            maxHoldingTradingDays = 20,
        )
        rig.store.positions.save(levelPosition(PaperBook.RULES, hynix))
        rig.store.positions.save(levelPosition(PaperBook.TEAM, SAMSUNG))
        val rising = weekdaysAfter(LocalDate.of(2026, 11, 10), 6).map { DailyClose(it, bd("11000")) }
        rig.quotes.closes[hynix] = rising
        rig.quotes.closes[SAMSUNG] = rising
        rig.price("11000")
        rig.price("11000", hynix)

        val report = rig.cycle.run()
        val rules = assertNotNull(rig.store.positions.find(PaperBook.RULES, hynix))
        assertEquals(bd("10800"), rules.stopPrice, "11000 - 2 ATR")
        assertTrue(rules.trailing)
        val team = assertNotNull(rig.teamPosition())
        assertEquals(bd("9500"), team.stopPrice)
        assertEquals(false, team.trailing)
        assertEquals(bd("10000"), team.highestClose)
        assertEquals(listOf(hynix.value), report.raisedStops)
    }

    /**
     * OrderGateway는 TEAM 주문을 PAPER 밖의 모드에서 거절한다. 지금은 TradingMode에 PAPER뿐이라 그 분기를 부를 수 없다.
     * 모드가 늘면 이 테스트가 깨지고, 그때 거절을 직접 시험하는 테스트로 바꾼다(ADR-0037).
     */
    @Test
    fun theTeamBookTradesInPaperModeOnly() {
        assertEquals(listOf(TradingMode.PAPER), TradingMode.entries)
        val rig = teamRig()
        rig.decide(TeamAction.BUY)
        rig.cycle.run()
        assertEquals(TradingMode.PAPER, rig.gateway.mode)
        assertTrue(rig.teamOrders().isNotEmpty())
        assertTrue(rig.teamOrders().all { it.mode == TradingMode.PAPER })
    }

    /** ADR-0038 4절: 정해진 회의와 사건 회의의 결정이 같은 종목에 겹치면 가장 늦게 정한 것만 쓴다. */
    @Test
    fun whenTwoValidDecisionsNameTheSameSymbolOnlyTheLaterOneIsUsed() {
        val rig = teamRig()
        rig.decide(TeamAction.BUY, id = "pre-open", ago = Duration.ofHours(2))
        rig.decide(TeamAction.HOLD, id = "event", ago = Duration.ofMinutes(5))
        rig.cycle.run()
        assertTrue(rig.teamSubmits(OrderKind.ENTRY).isEmpty(), "the earlier buy is not used")
        assertNull(rig.teamPosition())
        val team =
            assertNotNull(
                rig.cycle
                    .run()
                    .selection
                    ?.paths
                    ?.single { it.id == "team" },
            )
        assertEquals(1, team.candidates)

        val later = teamRig()
        later.decide(TeamAction.HOLD, id = "pre-open", ago = Duration.ofHours(2))
        later.decide(TeamAction.BUY, id = "event", ago = Duration.ofMinutes(5))
        later.cycle.run()
        val sent = later.teamSubmits(OrderKind.ENTRY).single()
        assertEquals(SAMSUNG, sent.symbol)
        assertEquals(
            "event",
            later
                .teamOrders()
                .single()
                .inputSnapshot.values[PlanKeys.TEAM_DECISION_ID],
        )
    }
}
