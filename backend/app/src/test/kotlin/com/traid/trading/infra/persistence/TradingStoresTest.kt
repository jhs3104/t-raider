package com.traid.trading.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.DbTest
import com.traid.trading.command.application.BacktestRecord
import com.traid.trading.command.application.BacktestResult
import com.traid.trading.command.application.BrokerFill
import com.traid.trading.command.application.BrokerOrderRequest
import com.traid.trading.command.application.BrokerOrderStatus
import com.traid.trading.command.application.BrokerSubmitResult
import com.traid.trading.command.application.EngineRuntime
import com.traid.trading.command.application.EngineStatus
import com.traid.trading.command.application.EquityPoint
import com.traid.trading.command.application.FillProcessor
import com.traid.trading.command.application.MembershipStatus
import com.traid.trading.command.application.PaperBroker
import com.traid.trading.command.application.Quote
import com.traid.trading.command.application.QuoteSource
import com.traid.trading.command.application.RuleStat
import com.traid.trading.command.application.SelectionStatus
import com.traid.trading.command.application.TransactionRunner
import com.traid.trading.command.domain.entity.ClosedTrade
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.entity.PendingFxSettlement
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.vo.CostAssumptions
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.LimitsState
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.TradingMode
import com.traid.trading.command.domain.vo.UnsettledTrade
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TradingStoresTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var txManager: PlatformTransactionManager

    private val t0 = Instant.parse("2026-11-19T01:00:00Z")
    private val samsung = Symbol("005930")
    private val fp = RulesFingerprint("v-test", "abc123")

    @BeforeEach
    fun clean() {
        listOf(
            "trading_order",
            "trading_position",
            "trading_daily_ledger",
            "trading_closed_trade",
            "trading_engine_status",
            "trading_kill_switch",
            "trading_backtest_result",
            "trading_paper_order",
            "trading_paper_position",
            "trading_paper_meta",
        ).forEach { jdbc.update("delete from $it") }
    }

    private fun bd(s: String) = BigDecimal(s)

    private fun limits() =
        LimitsState(LocalDate.of(2026, 11, 19), 2, 10, bd("-1500.5"), bd("30000"), 1, 5, bd("100000"), bd("500000"), false, true, 12)

    private fun order(
        id: String = "o-1",
        kind: OrderKind = OrderKind.ENTRY,
        side: Side = Side.BUY,
        qty: Int = 10,
        limit: String = "100",
        book: PaperBook = PaperBook.RULES,
    ) = Order.create(
        OrderIntent(
            book,
            "entry.judgment_sma",
            kind,
            samsung,
            Market.KR,
            side,
            qty,
            bd(limit),
            bd(limit),
            bd(limit).multiply(BigDecimal(qty)),
            InputSnapshot(t0, mapOf("probability" to "0.9", "modelId" to "jev"), listOf("j1", "j2")),
            protects = null,
        ),
        OrderId(id),
        limits(),
        t0,
    )

    @Test
    fun orderRoundTripKeepsRuleSnapshotLimitsModeAndFingerprint() {
        val repo = JdbcOrderRepository(jdbc) { fp }
        val o = order()
        repo.save(o)
        val back = assertNotNull(repo.find(o.id))
        assertEquals("entry.judgment_sma", back.ruleId)
        assertEquals(TradingMode.PAPER, back.mode)
        assertEquals(mapOf("probability" to "0.9", "modelId" to "jev"), back.inputSnapshot.values)
        assertEquals(listOf("j1", "j2"), back.inputSnapshot.judgmentIds)
        assertEquals(t0, back.inputSnapshot.at)
        assertEquals(2, back.limitsState.ordersToday)
        assertEquals(0, bd("-1500.5").compareTo(back.limitsState.realizedPnlKrw))
        assertTrue(back.limitsState.quoteStale)
        assertEquals(12L, back.limitsState.quoteAgeSeconds)
        assertEquals(fp, repo.fingerprintOf(o.id))
        assertEquals(OrderStatus.CREATED, back.status)
    }

    @Test
    fun savingAgainUpdatesStatusAndStoresTheFillWithTheOrder() {
        val repo = JdbcOrderRepository(jdbc) { fp }
        val o = order()
        repo.save(o)
        val submitted = o.submit(t0.plusSeconds(1))
        repo.save(submitted)
        val fill =
            com.traid.trading.command.domain.vo.Fill(
                "f-1",
                o.id,
                samsung,
                Market.KR,
                Side.BUY,
                10,
                bd("99"),
                bd("1.5"),
                t0.plusSeconds(5),
                true,
            )
        repo.save(submitted.fill(fill))
        val back = assertNotNull(repo.find(o.id))
        assertEquals(OrderStatus.FILLED, back.status)
        assertEquals("f-1", back.fill?.fillId)
        assertEquals(0, bd("99").compareTo(back.fill!!.price))
        assertEquals(true, back.fill!!.optimistic)
        assertEquals(fp, repo.fingerprintOf(o.id))
        assertEquals(1, repo.findByStatus(setOf(OrderStatus.FILLED)).size)
        assertTrue(repo.findByStatus(setOf(OrderStatus.SUBMITTED)).isEmpty())
        assertEquals(1, repo.findCreatedSince(t0).size)
        assertTrue(repo.findCreatedSince(t0.plusSeconds(1)).isEmpty())
    }

    @Test
    fun positionsLedgerAndClosedTradesRoundTrip() {
        val positions = JdbcPositionRepository(jdbc)
        val p =
            Position(PaperBook.RULES, samsung, Market.KR, 10, bd("100.5"), bd("1.2"), t0, "entry.judgment_sma", OrderId("o-1"), 10, bd("0"))
        positions.save(p)
        positions.save(p.copy(quantity = 4, realizedNative = bd("55")))
        val back = assertNotNull(positions.find(PaperBook.RULES, samsung))
        assertEquals(4, back.quantity)
        assertEquals(10, back.initialQuantity)
        assertEquals(1, positions.findAll().size)
        positions.delete(PaperBook.RULES, samsung)
        assertNull(positions.find(PaperBook.RULES, samsung))

        val ledgers = JdbcDailyLedgerRepository(jdbc)
        val day = LocalDate.of(2026, 11, 19)
        assertEquals(0, ledgers.get(PaperBook.RULES, day).ordersSubmitted)
        ledgers.save(DailyLedger(PaperBook.RULES, day, bd("-100"), 3, bd("5")))
        ledgers.save(DailyLedger(PaperBook.RULES, day, bd("-200"), 4, bd("6")))
        assertEquals(4, ledgers.get(PaperBook.RULES, day).ordersSubmitted)
        assertEquals(0, bd("-200").compareTo(ledgers.get(PaperBook.RULES, day).realizedPnlKrw))

        val trades = JdbcClosedTradeRepository(jdbc)
        trades.save(
            ClosedTrade(
                PaperBook.RULES,
                samsung,
                Market.KR,
                10,
                bd("100"),
                bd("110"),
                t0,
                t0.plusSeconds(60),
                "entry.judgment_sma",
                "exit.take_profit",
                bd("900"),
            ),
        )
        assertEquals("exit.take_profit", trades.findAll(PaperBook.RULES).single().exitRuleId)
    }

    @Test
    fun eachBookKeepsItsOwnOrdersPositionsLedgerTradesAndPendingFx() {
        val orders = JdbcOrderRepository(jdbc) { fp }
        orders.save(order(id = "r-1"))
        orders.save(order(id = "t-1", book = PaperBook.TEAM))
        assertEquals(PaperBook.TEAM, orders.find(OrderId("t-1"))!!.book)
        assertEquals(listOf("t-1"), orders.findByStatus(PaperBook.TEAM, setOf(OrderStatus.CREATED)).map { it.id.value })
        assertEquals(listOf("r-1"), orders.findCreatedSince(PaperBook.RULES, t0).map { it.id.value })
        assertEquals(2, orders.findByStatus(setOf(OrderStatus.CREATED)).size)

        val positions = JdbcPositionRepository(jdbc)
        val rules = Position(PaperBook.RULES, samsung, Market.KR, 10, bd("100"), bd("1"), t0, "entry.breakout", OrderId("r-1"))
        positions.save(rules)
        positions.save(rules.copy(book = PaperBook.TEAM, quantity = 3, entryOrderId = OrderId("t-1")))
        positions.save(rules.copy(quantity = 9))
        assertEquals(9, positions.find(PaperBook.RULES, samsung)!!.quantity)
        assertEquals(3, positions.find(PaperBook.TEAM, samsung)!!.quantity)
        assertEquals(PaperBook.TEAM, positions.findAll(PaperBook.TEAM).single().book)
        assertEquals(2, positions.findAll().size)
        positions.delete(PaperBook.TEAM, samsung)
        assertNull(positions.find(PaperBook.TEAM, samsung))
        assertNotNull(positions.find(PaperBook.RULES, samsung))

        val ledgers = JdbcDailyLedgerRepository(jdbc)
        val day = LocalDate.of(2026, 11, 19)
        ledgers.save(DailyLedger(PaperBook.TEAM, day, bd("-30000"), 2, bd("5")))
        assertEquals(PaperBook.TEAM, ledgers.get(PaperBook.TEAM, day).book)
        assertEquals(0, ledgers.get(PaperBook.RULES, day).ordersSubmitted)
        ledgers.save(DailyLedger(PaperBook.RULES, day, bd("0"), 1, bd("0")))
        assertEquals(2, ledgers.get(PaperBook.TEAM, day).ordersSubmitted)
        assertEquals(1, ledgers.get(PaperBook.RULES, day).ordersSubmitted)

        val trades = JdbcClosedTradeRepository(jdbc)
        trades.save(
            ClosedTrade(PaperBook.TEAM, samsung, Market.KR, 3, bd("100"), bd("90"), t0, t0.plusSeconds(60), "team", "exit", bd("-30")),
        )
        assertEquals(PaperBook.TEAM, trades.findAll(PaperBook.TEAM).single().book)
        assertTrue(trades.findAll(PaperBook.RULES).isEmpty())

        val pending = JdbcPendingFxRepository(jdbc)
        val oid = OrderId("fx-team-1")
        pending.take(oid)
        pending.save(PendingFxSettlement(PaperBook.TEAM, oid, Symbol("AAPL"), Market.US, t0, bd("-1"), bd("0.1"), null))
        assertEquals(PaperBook.TEAM, pending.findAll().single { it.orderId == oid }.book)
        assertEquals(true, pending.unsettled(PaperBook.TEAM).hasLoss)
        assertEquals(false, pending.unsettled(PaperBook.RULES).hasLoss)
        pending.take(oid)
    }

    @Test
    fun thePaperBrokerStoreKeepsPositionsPerBookAcrossARestart() {
        val store = JdbcPaperBrokerStore(jdbc)
        val quotes = FixedQuotes(bd("100"))
        val first = broker(quotes, store)
        first.submit(BrokerOrderRequest(PaperBook.RULES, OrderId("rb"), samsung, Market.KR, Side.BUY, 10, bd("100"), OrderKind.ENTRY))
        first.submit(BrokerOrderRequest(PaperBook.TEAM, OrderId("tb"), samsung, Market.KR, Side.BUY, 4, bd("100"), OrderKind.ENTRY))
        assertEquals(2, first.pollFills().size)
        val second = broker(quotes, store)
        assertEquals(mapOf(PaperBook.RULES to 10, PaperBook.TEAM to 4), second.positions().associate { it.book to it.quantity })
        assertEquals(
            "TEAM",
            jdbc.queryForObject("select book from trading_paper_order where order_id = 'tb'", String::class.java),
        )
        assertTrue(
            second.submit(BrokerOrderRequest(PaperBook.TEAM, OrderId("ts"), samsung, Market.KR, Side.SELL, 5, bd("100"), OrderKind.EXIT))
                is BrokerSubmitResult.Rejected,
        )
    }

    @Test
    fun pendingFxSettlementsRoundTripAreKeyedByOrderAndTakenExactlyOnce() {
        val pending = JdbcPendingFxRepository(jdbc)
        val trade =
            UnsettledTrade(
                PaperBook.RULES,
                Symbol("AAPL"),
                Market.US,
                2,
                bd("100"),
                bd("90"),
                t0,
                t0.plusSeconds(60),
                "e",
                "protective.stop_loss",
                bd("-22"),
            )
        val oid = OrderId("fx-order-1")
        val loss = PendingFxSettlement(PaperBook.RULES, oid, Symbol("AAPL"), Market.US, t0.plusSeconds(60), bd("-22"), bd("1"), trade)
        pending.take(oid)
        pending.save(loss)
        assertFailsWith<Exception> { pending.save(loss) }
        val back = pending.findAll().single { it.orderId == oid }
        assertEquals(0, bd("-22").compareTo(back.realizedNative))
        assertEquals(0, bd("-22").compareTo(back.trade!!.netPnlNative))
        assertEquals("protective.stop_loss", back.trade!!.exitRuleId)
        assertEquals(true, pending.unsettled(PaperBook.RULES).hasLoss)
        assertEquals(true, pending.take(oid))
        assertEquals(false, pending.take(oid))
        pending.save(loss.copy(orderId = OrderId("fx-order-2"), realizedNative = bd("5"), trade = null))
        assertEquals(false, pending.unsettled(PaperBook.RULES).hasLoss)
        pending.take(OrderId("fx-order-2"))
    }

    @Test
    fun overlongReasonsAndSourcesAreTruncatedByTheStoreInsteadOfFailingTheWrite() {
        val status = JdbcEngineStatusStore(jdbc)
        val long = "x".repeat(3000)
        status.save(EngineStatus(TradingMode.PAPER, KillSwitchState(KillLevel.HALT, long, t0, "s".repeat(60)), t0, long))
        status.heartbeat(TradingMode.PAPER, t0, EngineRuntime("v1", "h1", true, long, emptyMap()))
        val s = assertNotNull(status.find())
        assertEquals(500, s.killSwitch.reason!!.length)
        assertEquals(20, s.killSwitch.source!!.length)
        assertEquals(500, s.entriesDisabledReason!!.length)
        assertEquals(2000, s.lastCycleSummary!!.length)
    }

    @Test
    fun aLevelPositionKeepsItsPlanAndARowFromBeforeTheChangeReadsAsFixed() {
        val positions = JdbcPositionRepository(jdbc)
        jdbc.update(
            """insert into trading_position (symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id,
               initial_quantity, realized_native) values ('005930', 'KR', 3, 100, 0, ?, 'entry.judgment_sma', 'o-0', 3, 0)""",
            java.sql.Timestamp.from(t0),
        )
        val old = assertNotNull(positions.find(PaperBook.RULES, samsung))
        assertEquals(com.traid.trading.command.domain.vo.ExitPolicy.FIXED, old.exitPolicy)
        assertNull(old.stopPrice)
        assertNull(old.maxHoldingTradingDays)
        assertEquals(false, old.trailing)

        val level =
            old.copy(
                entryRuleId = "entry.breakout",
                exitPolicy = com.traid.trading.command.domain.vo.ExitPolicy.LEVEL,
                stopPrice = bd("94"),
                targetPrice = bd("110"),
                entryAtr = bd("2.75"),
                highestClose = bd("101.5"),
                trailing = true,
                maxHoldingTradingDays = 10,
            )
        positions.save(level)
        val back = assertNotNull(positions.find(PaperBook.RULES, samsung))
        assertEquals(com.traid.trading.command.domain.vo.ExitPolicy.LEVEL, back.exitPolicy)
        assertEquals(0, bd("94").compareTo(back.stopPrice!!))
        assertEquals(0, bd("110").compareTo(back.targetPrice!!))
        assertEquals(0, bd("2.75").compareTo(back.entryAtr!!))
        assertEquals(0, bd("101.5").compareTo(back.highestClose!!))
        assertEquals(true, back.trailing)
        assertEquals(10, back.maxHoldingTradingDays)
        positions.save(back.copy(stopPrice = bd("99")))
        assertEquals(0, bd("99").compareTo(positions.find(PaperBook.RULES, samsung)!!.stopPrice!!))
        assertEquals(10, positions.find(PaperBook.RULES, samsung)!!.maxHoldingTradingDays)
    }

    @Test
    fun thePathStatusRoundTripsInTheSelectionJson() {
        val status = JdbcEngineStatusStore(jdbc)
        val sel =
            SelectionStatus(
                scope = "INDEX_MEMBERS",
                at = t0,
                markets = emptyList(),
                candidates = listOf("005930"),
                maxCandidates = 10,
                qualified = 0,
                passedMembership = 0,
                entered = 0,
                rejected = 0,
                rejections = emptyMap(),
                paths =
                    listOf(
                        com.traid.trading.command.application
                            .PathStatus("entry.judgment_sma", true, 0, 0, 0, emptyMap()),
                        com.traid.trading.command.application.PathStatus(
                            "entry.breakout",
                            true,
                            1,
                            1,
                            2,
                            linkedMapOf("not_enough_room" to 2),
                            listOf(
                                com.traid.trading.command.application.ScanStatus(
                                    Market.KR,
                                    LocalDate.of(2026, 11, 18),
                                    true,
                                    30,
                                    30,
                                    3,
                                    linkedMapOf("no_breakout" to 25, "volume_too_low" to 2),
                                    t0,
                                ),
                            ),
                        ),
                    ),
            )
        status.save(EngineStatus(TradingMode.PAPER, KillSwitchState(KillLevel.NONE, null, t0), t0, "s", selection = sel))
        assertEquals(sel, assertNotNull(status.find()).selection)
    }

    @Test
    fun theSelectionStatusRoundTripsAndASaveWithoutOneKeepsTheLastValue() {
        val status = JdbcEngineStatusStore(jdbc)
        val sel =
            SelectionStatus(
                scope = "INDEX_MEMBERS",
                at = t0,
                markets =
                    listOf(
                        MembershipStatus(Market.KR, true, null, t0.minusSeconds(86400), 200),
                        MembershipStatus(Market.US, false, "index members of US are missing", null, 0),
                    ),
                candidates = listOf("005930", "000660"),
                maxCandidates = 10,
                qualified = 5,
                passedMembership = 3,
                entered = 1,
                rejected = 4,
                rejections = linkedMapOf("not_index_member" to 2, "not_above_sma" to 1, "limit:MAX_HOLDINGS" to 1),
            )
        val halt = KillSwitchState(KillLevel.NONE, null, t0)
        status.save(EngineStatus(TradingMode.PAPER, halt, t0, "s", selection = sel))
        assertEquals(sel, assertNotNull(status.find()).selection)
        assertEquals(
            listOf("not_index_member", "not_above_sma", "limit:MAX_HOLDINGS"),
            status
                .find()!!
                .selection!!
                .rejections.keys
                .toList(),
        )
        status.save(EngineStatus(TradingMode.PAPER, halt, t0.plusSeconds(1), "startup"))
        assertEquals(sel, status.find()!!.selection)
    }

    @Test
    fun engineStatusAndKillSwitchRoundTrip() {
        val status = JdbcEngineStatusStore(jdbc)
        assertNull(status.find())
        status.save(
            EngineStatus(
                TradingMode.PAPER,
                KillSwitchState(KillLevel.PAUSE_ENTRIES, "drill", t0, "db"),
                t0,
                "summary",
                alerts = listOf("a1"),
            ),
        )
        status.heartbeat(
            TradingMode.PAPER,
            t0.plusSeconds(1),
            EngineRuntime(
                "v1",
                "h1",
                false,
                "toss key missing",
                mapOf(
                    "judgments" to true,
                ),
            ),
        )
        val s = assertNotNull(status.find())
        assertEquals(KillLevel.PAUSE_ENTRIES, s.killSwitch.level)
        assertEquals("db", s.killSwitch.source)
        assertEquals(t0.plusSeconds(1), s.heartbeatAt)
        assertEquals("v1", s.rulesVersion)
        assertEquals(false, s.tossConfigured)
        assertEquals("toss key missing", s.entriesDisabledReason)
        assertEquals(mapOf("judgments" to true), s.staleInputs)
        assertEquals(listOf("a1"), s.alerts)

        val ks = JdbcKillSwitchStore(jdbc)
        assertNull(ks.read())
        ks.write(KillSwitchState(KillLevel.HALT, "stop", t0, "db"), "app", t0)
        assertEquals(KillLevel.HALT, ks.read()!!.level)
        ks.write(KillSwitchState(KillLevel.NONE, null, t0, null), "app", t0.plusSeconds(1))
        assertEquals(KillLevel.NONE, ks.read()!!.level)

        val seen = ks.read()!!
        assertEquals(true, ks.writeIfUnchanged(seen, KillSwitchState(KillLevel.HALT, "engine", t0, "db"), "engine", t0.plusSeconds(2)))
        assertEquals(KillLevel.HALT, ks.read()!!.level)
        assertEquals(
            false,
            ks.writeIfUnchanged(seen, KillSwitchState(KillLevel.PAUSE_ENTRIES, "stale", t0, "db"), "engine", t0.plusSeconds(3)),
        )
        assertEquals(KillLevel.HALT, ks.read()!!.level)
        ks.write(KillSwitchState(KillLevel.NONE, null, t0, null), "app", t0.plusSeconds(4))
    }

    @Test
    fun backtestResultRoundTripKeepsTradesEquityAndPriceOnlyFlag() {
        val store = JdbcBacktestResultStore(jdbc)
        assertNull(store.latest())
        val trade =
            ClosedTrade(
                PaperBook.RULES,
                samsung,
                Market.KR,
                10,
                bd("100"),
                bd("110"),
                t0,
                t0.plusSeconds(60),
                "entry.judgment_sma",
                "exit.take_profit",
                bd("900"),
            )
        val result =
            BacktestResult(
                listOf(trade),
                bd("900"),
                bd("100"),
                bd("1.0"),
                1,
                listOf(RuleStat("entry.judgment_sma", 1, 1, bd("900"))),
                listOf(RuleStat("exit.take_profit", 1, 1, bd("900"))),
                mapOf("PRICE_BAND" to 2),
                2,
                emptyList(),
                listOf(EquityPoint(t0, bd("10"))),
            )
        store.save(BacktestRecord(t0, "v1", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 1), result, priceOnly = true))
        store.save(
            BacktestRecord(
                t0.plusSeconds(5),
                "v2",
                null,
                null,
                result,
                priceOnly = false,
                entryPaths = listOf("entry.breakout"),
                exitPolicy = com.traid.trading.command.domain.vo.ExitPolicy.LEVEL,
            ),
        )
        val latest = store.latest()!!
        assertEquals("v2", latest.ruleSetVersion)
        assertEquals(false, latest.priceOnly)
        assertEquals(listOf("entry.breakout"), latest.entryPaths)
        assertEquals(com.traid.trading.command.domain.vo.ExitPolicy.LEVEL, latest.exitPolicy)
        assertEquals(1, latest.result.trades.size)
        assertEquals(mapOf("PRICE_BAND" to 2), latest.result.refusals)
        assertEquals(1, latest.result.equityCurve.size)
        assertEquals(
            "exit.take_profit",
            latest.result.byExitRule
                .single()
                .ruleId,
        )
        assertEquals(false, latest.chartFilter)
        store.save(
            BacktestRecord(t0.plusSeconds(9), "v3", null, null, result, entryPaths = listOf("entry.judgment_sma"), chartFilter = true),
        )
        val filtered = store.latest()!!
        assertEquals("v3", filtered.ruleSetVersion)
        assertEquals(true, filtered.chartFilter)
        assertEquals(listOf("entry.judgment_sma"), filtered.entryPaths)
    }

    private class FixedQuotes(
        var price: BigDecimal,
    ) : QuoteSource {
        override fun lastPrice(
            symbol: Symbol,
            market: Market,
        ) = Quote(price, Instant.parse("2026-11-19T01:00:00Z"))

        override fun dailyCloses(
            symbol: Symbol,
            market: Market,
            before: LocalDate,
            count: Int,
        ): List<DailyClose> = emptyList()

        override fun usdKrwQuote() = Quote(BigDecimal.ONE, Instant.parse("2026-11-19T01:00:00Z"))
    }

    private fun broker(
        quotes: QuoteSource,
        store: JdbcPaperBrokerStore,
    ) = PaperBroker(quotes, CostAssumptions(), Clock.fixed(t0, ZoneOffset.UTC), store)

    @Test
    fun paperBrokerKeepsOpenOrdersProtectiveOrdersAndPositionsAcrossARestart() {
        val store = JdbcPaperBrokerStore(jdbc)
        val quotes = FixedQuotes(bd("100"))
        val first = broker(quotes, store)
        first.submit(BrokerOrderRequest(PaperBook.RULES, OrderId("b1"), samsung, Market.KR, Side.BUY, 10, bd("100"), OrderKind.ENTRY))
        val fills: List<BrokerFill> = first.pollFills()
        assertEquals(1, fills.size)
        first.submit(BrokerOrderRequest(PaperBook.RULES, OrderId("p1"), samsung, Market.KR, Side.SELL, 10, bd("95"), OrderKind.PROTECTIVE))
        quotes.price = bd("200")
        first.submit(
            BrokerOrderRequest(PaperBook.RULES, OrderId("b2"), Symbol("000660"), Market.KR, Side.BUY, 1, bd("100"), OrderKind.ENTRY),
        )

        val second = broker(quotes, store)
        assertEquals(setOf(OrderId("p1"), OrderId("b2")), second.openOrders().map { it.orderId }.toSet())
        assertEquals(10, second.positions().single().quantity)
        assertEquals(
            BrokerOrderStatus.FILLED,
            (second.find(OrderId("b1")) as com.traid.trading.command.application.BrokerLookup.Found).state.status,
        )
        assertEquals(
            BrokerSubmitResult.Accepted,
            second.submit(
                BrokerOrderRequest(PaperBook.RULES, OrderId("p1"), samsung, Market.KR, Side.SELL, 10, bd("95"), OrderKind.PROTECTIVE),
            ),
        )
        quotes.price = bd("90")
        val after = second.pollFills()
        assertTrue(after.any { it.orderId == OrderId("p1") })
        assertTrue(after.single { it.orderId == OrderId("p1") }.fillId != fills.single().fillId)
    }

    private class FailingLedgers(
        private val delegate: DailyLedgerRepository,
    ) : DailyLedgerRepository by delegate {
        override fun save(ledger: DailyLedger): Unit = error("injected failure after the order and position were written")
    }

    @Test
    fun aFailureInTheMiddleOfAFillLeavesNoPartialState() {
        val orders: OrderRepository = JdbcOrderRepository(jdbc) { fp }
        val positions = JdbcPositionRepository(jdbc)
        val ledgers = JdbcDailyLedgerRepository(jdbc)
        val trades = JdbcClosedTradeRepository(jdbc)
        val quotes = FixedQuotes(bd("100"))
        val clock = Clock.fixed(t0, ZoneOffset.UTC)
        val broker = broker(quotes, JdbcPaperBrokerStore(jdbc))
        val o = order(id = "o-fill").submit(t0)
        orders.save(order(id = "o-fill"))
        orders.save(o)
        val fill = BrokerFill("f-9", o.id, samsung, Market.KR, Side.BUY, 10, bd("100"), bd("1"), t0.plusSeconds(2), true)

        val processor =
            FillProcessor(
                broker,
                orders,
                positions,
                FailingLedgers(ledgers),
                trades,
                quotes,
                clock,
                JdbcPendingFxRepository(jdbc),
                SpringTransactionRunner(txManager),
            )
        assertFailsWith<IllegalStateException> { processor.apply(fill) }

        assertEquals(OrderStatus.SUBMITTED, orders.find(o.id)!!.status)
        assertNull(positions.find(PaperBook.RULES, samsung))
        assertEquals(0, ledgers.get(PaperBook.RULES, DailyLedger.dateOf(fill.at)).ordersSubmitted)

        val ok =
            FillProcessor(
                broker,
                orders,
                positions,
                ledgers,
                trades,
                quotes,
                clock,
                JdbcPendingFxRepository(jdbc),
                SpringTransactionRunner(txManager),
            )
        assertTrue(ok.apply(fill))
        assertEquals(OrderStatus.FILLED, orders.find(o.id)!!.status)
        assertNotNull(positions.find(PaperBook.RULES, samsung))
        assertTrue(!ok.apply(fill), "the same fill is applied once")
    }

    @Test
    fun passThroughRunnerExistsForInMemoryPaths() {
        assertEquals(3, TransactionRunner.PassThrough.inTransaction { 3 })
    }

    private class FailingPositionsStore(
        private val delegate: JdbcPaperBrokerStore,
    ) : com.traid.trading.command.application.PaperBrokerStore by delegate {
        override fun savePositions(
            positions: List<com.traid.trading.command.application.BrokerPosition>,
            fillSeq: Int,
        ): Unit = error("injected failure while saving positions")
    }

    @Test
    fun aFillIsSavedAtomicallyOrderAndPositionsTogether() {
        val quotes = FixedQuotes(bd("200"))
        val tx = SpringTransactionRunner(txManager)
        val real = JdbcPaperBrokerStore(jdbc)
        val failing = PaperBroker(quotes, CostAssumptions(), Clock.fixed(t0, ZoneOffset.UTC), FailingPositionsStore(real), tx)
        failing.submit(BrokerOrderRequest(PaperBook.RULES, OrderId("a1"), samsung, Market.KR, Side.BUY, 10, bd("100"), OrderKind.ENTRY))
        quotes.price = bd("100")
        assertFailsWith<IllegalStateException> { failing.pollFills() }
        val row = jdbc.queryForMap("select status, fill_id from trading_paper_order where order_id = 'a1'")
        assertEquals("OPEN", row["status"])
        assertNull(row["fill_id"])
        assertEquals(0, jdbc.queryForObject("select count(*) from trading_paper_position", Int::class.java))
        val restarted = broker(quotes, real)
        assertEquals(1, restarted.pollFills().size)
        assertEquals(1, jdbc.queryForObject("select count(*) from trading_paper_position", Int::class.java))
    }
}
