package com.traid.trading.infra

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
import com.traid.trading.command.domain.ClosedTrade
import com.traid.trading.command.domain.CostAssumptions
import com.traid.trading.command.domain.DailyClose
import com.traid.trading.command.domain.DailyLedger
import com.traid.trading.command.domain.DailyLedgerRepository
import com.traid.trading.command.domain.InputSnapshot
import com.traid.trading.command.domain.KillLevel
import com.traid.trading.command.domain.KillSwitchState
import com.traid.trading.command.domain.LimitsState
import com.traid.trading.command.domain.Order
import com.traid.trading.command.domain.OrderId
import com.traid.trading.command.domain.OrderIntent
import com.traid.trading.command.domain.OrderKind
import com.traid.trading.command.domain.OrderRepository
import com.traid.trading.command.domain.OrderStatus
import com.traid.trading.command.domain.PendingFxSettlement
import com.traid.trading.command.domain.Position
import com.traid.trading.command.domain.Side
import com.traid.trading.command.domain.TradingMode
import com.traid.trading.command.domain.UnsettledTrade
import com.traid.trading.infra.persistence.JdbcBacktestResultStore
import com.traid.trading.infra.persistence.JdbcClosedTradeRepository
import com.traid.trading.infra.persistence.JdbcDailyLedgerRepository
import com.traid.trading.infra.persistence.JdbcEngineStatusStore
import com.traid.trading.infra.persistence.JdbcKillSwitchStore
import com.traid.trading.infra.persistence.JdbcOrderRepository
import com.traid.trading.infra.persistence.JdbcPaperBrokerStore
import com.traid.trading.infra.persistence.JdbcPendingFxRepository
import com.traid.trading.infra.persistence.JdbcPositionRepository
import com.traid.trading.infra.persistence.RulesFingerprint
import com.traid.trading.infra.persistence.SpringTransactionRunner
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
    ) = Order.create(
        OrderIntent(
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
            com.traid.trading.command.domain.Fill(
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
        // 규칙 버전·해시는 처음 저장한 값이 그대로다.
        assertEquals(fp, repo.fingerprintOf(o.id))
        assertEquals(1, repo.findByStatus(setOf(OrderStatus.FILLED)).size)
        assertTrue(repo.findByStatus(setOf(OrderStatus.SUBMITTED)).isEmpty())
        assertEquals(1, repo.findCreatedSince(t0).size)
        assertTrue(repo.findCreatedSince(t0.plusSeconds(1)).isEmpty())
    }

    @Test
    fun positionsLedgerAndClosedTradesRoundTrip() {
        val positions = JdbcPositionRepository(jdbc)
        val p = Position(samsung, Market.KR, 10, bd("100.5"), bd("1.2"), t0, "entry.judgment_sma", OrderId("o-1"), 10, bd("0"))
        positions.save(p)
        positions.save(p.copy(quantity = 4, realizedNative = bd("55")))
        val back = assertNotNull(positions.find(samsung))
        assertEquals(4, back.quantity)
        assertEquals(10, back.initialQuantity)
        assertEquals(1, positions.findAll().size)
        positions.delete(samsung)
        assertNull(positions.find(samsung))

        val ledgers = JdbcDailyLedgerRepository(jdbc)
        val day = LocalDate.of(2026, 11, 19)
        assertEquals(0, ledgers.get(day).ordersSubmitted)
        ledgers.save(DailyLedger(day, bd("-100"), 3, bd("5")))
        ledgers.save(DailyLedger(day, bd("-200"), 4, bd("6")))
        assertEquals(4, ledgers.get(day).ordersSubmitted)
        assertEquals(0, bd("-200").compareTo(ledgers.get(day).realizedPnlKrw))

        val trades = JdbcClosedTradeRepository(jdbc)
        trades.save(
            ClosedTrade(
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
        assertEquals("exit.take_profit", trades.findAll().single().exitRuleId)
    }

    @Test
    fun pendingFxSettlementsRoundTripAreKeyedByOrderAndTakenExactlyOnce() {
        val pending = JdbcPendingFxRepository(jdbc)
        val trade =
            UnsettledTrade(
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
        val loss = PendingFxSettlement(oid, Symbol("AAPL"), Market.US, t0.plusSeconds(60), bd("-22"), bd("1"), trade)
        pending.take(oid)
        pending.save(loss)
        assertFailsWith<Exception> { pending.save(loss) } // 주문마다 한 줄. 덮어쓰지 않는다
        val back = pending.findAll().single { it.orderId == oid }
        assertEquals(0, bd("-22").compareTo(back.realizedNative))
        assertEquals(0, bd("-22").compareTo(back.trade!!.netPnlNative))
        assertEquals("protective.stop_loss", back.trade!!.exitRuleId)
        assertEquals(true, pending.unsettled().hasLoss)
        // 정확히 한 번만 지워진다.
        assertEquals(true, pending.take(oid))
        assertEquals(false, pending.take(oid))
        pending.save(loss.copy(orderId = OrderId("fx-order-2"), realizedNative = bd("5"), trade = null))
        assertEquals(false, pending.unsettled().hasLoss) // 이익은 막지 않는다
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
        // V32 이전의 줄: 새 열을 채우지 않는다. 열 기본값이 옛 고정 정책(FIXED)이다.
        jdbc.update(
            """insert into trading_position (symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id,
               initial_quantity, realized_native) values ('005930', 'KR', 3, 100, 0, ?, 'entry.judgment_sma', 'o-0', 3, 0)""",
            java.sql.Timestamp.from(t0),
        )
        val old = assertNotNull(positions.find(samsung))
        assertEquals(com.traid.trading.command.domain.ExitPolicy.FIXED, old.exitPolicy)
        assertNull(old.stopPrice)
        assertNull(old.maxHoldingTradingDays)
        assertEquals(false, old.trailing)

        val level =
            old.copy(
                entryRuleId = "entry.breakout",
                exitPolicy = com.traid.trading.command.domain.ExitPolicy.LEVEL,
                stopPrice = bd("94"),
                targetPrice = bd("110"),
                entryAtr = bd("2.75"),
                highestClose = bd("101.5"),
                trailing = true,
                maxHoldingTradingDays = 10,
            )
        positions.save(level)
        val back = assertNotNull(positions.find(samsung))
        assertEquals(com.traid.trading.command.domain.ExitPolicy.LEVEL, back.exitPolicy)
        assertEquals(0, bd("94").compareTo(back.stopPrice!!))
        assertEquals(0, bd("110").compareTo(back.targetPrice!!))
        assertEquals(0, bd("2.75").compareTo(back.entryAtr!!))
        assertEquals(0, bd("101.5").compareTo(back.highestClose!!))
        assertEquals(true, back.trailing)
        assertEquals(10, back.maxHoldingTradingDays)
        // 손절을 올리는 저장이 다른 칸을 건드리지 않는다.
        positions.save(back.copy(stopPrice = bd("99")))
        assertEquals(0, bd("99").compareTo(positions.find(samsung)!!.stopPrice!!))
        assertEquals(10, positions.find(samsung)!!.maxHoldingTradingDays)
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
        // 시작할 때처럼 선정 결과 없이 저장해도 마지막 값은 지워지지 않는다.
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

        // 비교 후 교체: 읽은 값과 같을 때만 쓴다.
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
                exitPolicy = com.traid.trading.command.domain.ExitPolicy.LEVEL,
            ),
        )
        val latest = store.latest()!!
        assertEquals("v2", latest.ruleSetVersion)
        assertEquals(false, latest.priceOnly)
        assertEquals(listOf("entry.breakout"), latest.entryPaths)
        assertEquals(com.traid.trading.command.domain.ExitPolicy.LEVEL, latest.exitPolicy)
        assertEquals(1, latest.result.trades.size)
        assertEquals(mapOf("PRICE_BAND" to 2), latest.result.refusals)
        assertEquals(1, latest.result.equityCurve.size)
        assertEquals(
            "exit.take_profit",
            latest.result.byExitRule
                .single()
                .ruleId,
        )
        // 차트 거름망(ADR-0024)을 켰는지는 결과 JSON 안에 남는다. 거름망 전의 기록과 켜지 않은 기록은 false로 읽힌다.
        assertEquals(false, latest.chartFilter)
        store.save(
            BacktestRecord(t0.plusSeconds(9), "v3", null, null, result, entryPaths = listOf("entry.judgment_sma"), chartFilter = true),
        )
        val filtered = store.latest()!!
        assertEquals("v3", filtered.ruleSetVersion)
        assertEquals(true, filtered.chartFilter)
        assertEquals(listOf("entry.judgment_sma"), filtered.entryPaths)
    }

    // --- PaperBroker가 재시작을 견디는가 ---------------------------------------------------------------------------------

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
        // 매수 체결로 보유 종목을 만들고, 보호 주문과 체결되지 않을 매수 주문을 남긴다.
        first.submit(BrokerOrderRequest(OrderId("b1"), samsung, Market.KR, Side.BUY, 10, bd("100"), OrderKind.ENTRY))
        val fills: List<BrokerFill> = first.pollFills()
        assertEquals(1, fills.size)
        first.submit(BrokerOrderRequest(OrderId("p1"), samsung, Market.KR, Side.SELL, 10, bd("95"), OrderKind.PROTECTIVE))
        quotes.price = bd("200")
        first.submit(BrokerOrderRequest(OrderId("b2"), Symbol("000660"), Market.KR, Side.BUY, 1, bd("100"), OrderKind.ENTRY))

        val second = broker(quotes, store) // 재시작
        assertEquals(setOf(OrderId("p1"), OrderId("b2")), second.openOrders().map { it.orderId }.toSet())
        assertEquals(10, second.positions().single().quantity)
        assertEquals(
            BrokerOrderStatus.FILLED,
            (second.find(OrderId("b1")) as com.traid.trading.command.application.BrokerLookup.Found).state.status,
        )
        // 같은 주문을 다시 내도 처음 결과다(멱등).
        assertEquals(
            BrokerSubmitResult.Accepted,
            second.submit(BrokerOrderRequest(OrderId("p1"), samsung, Market.KR, Side.SELL, 10, bd("95"), OrderKind.PROTECTIVE)),
        )
        // 체결 번호가 이어진다.
        quotes.price = bd("90")
        val after = second.pollFills()
        assertTrue(after.any { it.orderId == OrderId("p1") })
        assertTrue(after.single { it.orderId == OrderId("p1") }.fillId != fills.single().fillId)
    }

    // --- 체결 반영이 한 트랜잭션인가 -------------------------------------------------------------------------------------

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

        // 주문은 SUBMITTED 그대로, 보유 종목과 장부와 거래 기록은 없다. 다시 반영할 수 있다.
        assertEquals(OrderStatus.SUBMITTED, orders.find(o.id)!!.status)
        assertNull(positions.find(samsung))
        assertEquals(0, ledgers.get(DailyLedger.dateOf(fill.at)).ordersSubmitted)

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
        assertNotNull(positions.find(samsung))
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
        val quotes = FixedQuotes(bd("200")) // 아직 체결되지 않는다
        val tx = SpringTransactionRunner(txManager)
        val real = JdbcPaperBrokerStore(jdbc)
        val failing = PaperBroker(quotes, CostAssumptions(), Clock.fixed(t0, ZoneOffset.UTC), FailingPositionsStore(real), tx)
        failing.submit(BrokerOrderRequest(OrderId("a1"), samsung, Market.KR, Side.BUY, 10, bd("100"), OrderKind.ENTRY))
        quotes.price = bd("100")
        assertFailsWith<IllegalStateException> { failing.pollFills() }
        // 주문 저장도 되돌아갔다: DB에는 아직 OPEN이고 보유 종목은 없다.
        val row = jdbc.queryForMap("select status, fill_id from trading_paper_order where order_id = 'a1'")
        assertEquals("OPEN", row["status"])
        assertNull(row["fill_id"])
        assertEquals(0, jdbc.queryForObject("select count(*) from trading_paper_position", Int::class.java))
        // 재시작하면 DB의 상태(OPEN)에서 다시 시작하고 체결을 한 번만 낸다.
        val restarted = broker(quotes, real)
        assertEquals(1, restarted.pollFills().size)
        assertEquals(1, jdbc.queryForObject("select count(*) from trading_paper_position", Int::class.java))
    }
}
