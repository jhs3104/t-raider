package com.traid.engine

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.application.Broker
import com.traid.trading.command.application.EntryGate
import com.traid.trading.command.application.FakeQuotes
import com.traid.trading.command.application.FillProcessor
import com.traid.trading.command.application.FxSettler
import com.traid.trading.command.application.JudgmentSource
import com.traid.trading.command.application.OrderGateway
import com.traid.trading.command.application.PaperBroker
import com.traid.trading.command.application.PointInTimeJudgments
import com.traid.trading.command.application.PortfolioAssembler
import com.traid.trading.command.application.ReconcileOnStartup
import com.traid.trading.command.application.RunTradingCycle
import com.traid.trading.command.application.SteppingClock
import com.traid.trading.command.application.TradingCalendar
import com.traid.trading.command.application.bd
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.service.RuleEvaluatorService
import com.traid.trading.command.domain.vo.DailyClose
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.infra.file.TradingRulesLoader
import com.traid.trading.infra.persistence.JdbcClosedTradeRepository
import com.traid.trading.infra.persistence.JdbcDailyLedgerRepository
import com.traid.trading.infra.persistence.JdbcEngineStatusStore
import com.traid.trading.infra.persistence.JdbcOrderRepository
import com.traid.trading.infra.persistence.JdbcPaperBrokerStore
import com.traid.trading.infra.persistence.JdbcPositionRepository
import com.traid.trading.infra.persistence.RulesFingerprint
import com.traid.trading.infra.persistence.SpringTransactionRunner
import com.traid.trading.infra.persistence.ViewJudgmentSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaperCycleEndToEndTest {
    private lateinit var ctx: ConfigurableApplicationContext
    private lateinit var jdbc: JdbcTemplate
    private val samsung = Symbol("005930")

    // 출고 규칙(2026-12-05.2)은 판정 경로를 껐다(ADR-0035). 판정 경로의 진입·청산 흐름을 보려고 켠 사본을 쓴다.
    private val loaded = TradingRulesLoader.load(TestRulesFiles.shippedWithEnabled("entry").toString())
    private val fingerprint = RulesFingerprint(loaded.version, loaded.hash)
    private val clock = SteppingClock(Instant.parse("2026-11-19T01:00:00Z"))
    private val quotes = FakeQuotes().also { it.clock = clock }
    private val judgments = PointInTimeJudgments()

    @BeforeEach
    fun boot() {
        ctx =
            SpringApplicationBuilder(EngineApplication::class.java)
                .profiles("fake")
                .run(
                    "--traid.trading.autostart=false",
                    "--traid.trading.stop-file=build/no-such-stop-file",
                    // 환경변수에 토스 키가 있어도 비워서 실제 토스를 부르지 않는다.
                    "--traid.toss.client-id=",
                    "--traid.toss.client-secret=",
                )
        jdbc = ctx.getBean(JdbcTemplate::class.java)
        listOf(
            "trading_order",
            "trading_position",
            "trading_daily_ledger",
            "trading_closed_trade",
            "trading_engine_status",
            "trading_paper_order",
            "trading_paper_position",
            "trading_paper_meta",
        ).forEach { jdbc.update("delete from $it") }
        val days = generateSequence(LocalDate.of(2026, 11, 18)) { it.minusDays(1) }.take(20).toList().reversed()
        quotes.closes[samsung] = days.mapIndexed { i, d -> DailyClose(d, if (i == 19) bd("105") else bd("100")) }
        quotes.candles[samsung] =
            days.map {
                com.traid.trading.command.domain.vo
                    .DailyCandle(it, bd("100"), bd("101"), bd("99"), bd("100"), bd("1000"))
            }
        quotes.prices[samsung] = bd("106")
        judgments.all +=
            JudgmentInput(
                "j1",
                samsung,
                Market.KR,
                JudgmentDirection.POSITIVE,
                bd("0.9"),
                "jev",
                clock.now.minusSeconds(300),
                false,
                false,
                false,
                true,
            )
    }

    @AfterEach
    fun close() {
        ctx.close()
    }

    private class Engine(
        val broker: Broker,
        val cycle: RunTradingCycle,
        val reconcile: ReconcileOnStartup,
    )

    // 출고 규칙의 판정 경로는 고정 청산이다. 지지선 청산의 저장과 재시작을 보려고 판정 경로도 LEVEL로 바꾼다.
    // 이 시험은 지수 종가와 뉴스 관문의 판정을 넘기지 않으므로 두 관문을 끈다(켜 두면 모든 진입이 막힌다).
    private val rules =
        loaded.rules
            .withExitPolicyForAllPaths(com.traid.trading.command.domain.vo.ExitPolicy.LEVEL)
            .copy(
                marketTrendGate =
                    com.traid.trading.command.domain.vo
                        .MarketTrendGate(enabled = false),
                entryNewsGate =
                    com.traid.trading.command.domain.vo
                        .EntryNewsGate(enabled = false),
            )

    private fun engine(source: JudgmentSource = judgments): Engine {
        val orders = JdbcOrderRepository(jdbc) { fingerprint }
        val positions = JdbcPositionRepository(jdbc)
        val ledgers = JdbcDailyLedgerRepository(jdbc)
        val trades = JdbcClosedTradeRepository(jdbc)
        val tx = SpringTransactionRunner(ctx.getBean(PlatformTransactionManager::class.java))
        val pendingFx =
            com.traid.trading.infra.persistence
                .JdbcPendingFxRepository(jdbc)
        val broker = PaperBroker(quotes, loaded.rules.costs, clock, JdbcPaperBrokerStore(jdbc))
        val portfolios = PortfolioAssembler(positions, orders)
        var seq = jdbc.queryForObject("select count(*) from trading_order", Int::class.java)!!
        val killSwitch = { KillSwitchState(false) }
        val gateway =
            OrderGateway(
                broker,
                killSwitch,
                orders,
                ledgers,
                pendingFx,
                portfolios,
                loaded.limits,
                quotes,
                { OrderId("e2e-${++seq}") },
                clock,
                tx = tx,
            )
        val fills =
            FillProcessor(
                broker,
                orders,
                positions,
                ledgers,
                trades,
                quotes,
                clock,
                pendingFx,
                tx,
            )
        val watch = listOf(Instrument(samsung, Market.KR, "삼성전자"))
        val calendar = TradingCalendar { _, d -> d.dayOfWeek.value in 1..5 }
        val cycle =
            RunTradingCycle(
                rules,
                broker,
                gateway,
                fills,
                killSwitch,
                quotes,
                source,
                { watch },
                calendar,
                orders,
                positions,
                portfolios,
                JdbcEngineStatusStore(jdbc),
                clock,
                EntryGate.OPEN,
                FxSettler(pendingFx, quotes, ledgers, trades, clock, tx),
                membership = {
                    IndexMembership(
                        listOf(
                            IndexMemberSet(
                                "KOSPI200",
                                Market.KR,
                                clock.now.minus(Duration.ofDays(2)),
                                null,
                                listOf(IndexMember("KOSPI200", Market.KR, samsung, "삼성전자", 20.0)),
                            ),
                        ),
                    )
                },
            )
        return Engine(broker, cycle, ReconcileOnStartup(broker, orders, positions))
    }

    private fun count(sql: String) = jdbc.queryForObject(sql, Int::class.java)!!

    @Test
    fun theSelectionOfTheCycleIsPersistedWithoutSecrets() {
        engine().cycle.run()
        val sel = assertNotNull(JdbcEngineStatusStore(jdbc).find()!!.selection)
        assertEquals("INDEX_MEMBERS", sel.scope)
        assertEquals(listOf("005930"), sel.candidates)
        assertEquals(1, sel.entered)
        assertEquals(0, sel.rejected)
        assertTrue(sel.markets.single { it.market == Market.KR }.usable)
    }

    @Test
    fun entryFillProtectiveOrderStopClosedTradeAndLedger() {
        val e = engine()
        e.cycle.run()
        assertEquals(1, count("select count(*) from trading_order where kind = 'ENTRY' and status = 'SUBMITTED'"))
        e.cycle.run()
        assertEquals(1, count("select count(*) from trading_position"))
        assertEquals(1, count("select count(*) from trading_order where kind = 'PROTECTIVE' and status = 'SUBMITTED'"))
        assertEquals("LEVEL", jdbc.queryForObject("select exit_policy from trading_position", String::class.java))
        assertEquals(
            0,
            bd("100").compareTo(jdbc.queryForObject("select stop_price from trading_position", java.math.BigDecimal::class.java)!!),
        )

        val restarted = engine()
        assertTrue(restarted.reconcile.run().clean)
        restarted.cycle.run()
        assertEquals(1, count("select count(*) from trading_order where kind = 'PROTECTIVE'"))

        quotes.prices[samsung] = bd("99")
        clock.now = clock.now.plusSeconds(10)
        restarted.cycle.run()

        assertEquals(0, count("select count(*) from trading_position"))
        val trade = JdbcClosedTradeRepository(jdbc).findAll(PaperBook.RULES).single()
        assertEquals(RuleEvaluatorService.PROTECTIVE_LEVEL, trade.exitRuleId)
        assertEquals("entry.judgment_sma", trade.entryRuleId)
        assertTrue(trade.netPnlKrw.signum() < 0)
        val ledger = JdbcDailyLedgerRepository(jdbc).get(PaperBook.RULES, DailyLedger.dateOf(clock.now))
        assertTrue(ledger.realizedPnlKrw.signum() < 0)
        assertEquals(2, ledger.ordersSubmitted)
        assertEquals(0, count("select count(*) from trading_order where status in ('SUBMITTED', 'UNKNOWN')"))
    }

    @Test
    fun everyOrderRowHasARuleAnInputSnapshotLimitsAndTheRulesFingerprint() {
        val e = engine()
        e.cycle.run()
        e.cycle.run()
        quotes.prices[samsung] = bd("99")
        clock.now = clock.now.plusSeconds(10)
        e.cycle.run()
        val rows = jdbc.queryForList("select id, rule_id, input_snapshot, limits_state, mode, rules_version, rules_hash from trading_order")
        assertTrue(rows.size >= 2)
        for (row in rows) {
            assertTrue(row["rule_id"].toString().isNotBlank(), "rule id on ${row["id"]}")
            assertTrue(row["input_snapshot"].toString().contains("\"values\""), "snapshot on ${row["id"]}")
            assertTrue(row["limits_state"].toString().contains("ordersToday"), "limits state on ${row["id"]}")
            assertEquals("PAPER", row["mode"])
            assertEquals(loaded.version, row["rules_version"])
            assertEquals(loaded.hash, row["rules_hash"])
        }
        val entry = JdbcOrderRepository(jdbc) { fingerprint }.findByStatus(OrderStatus.entries.toSet()).first { it.kind == OrderKind.ENTRY }
        assertEquals(listOf("j1"), entry.inputSnapshot.judgmentIds)
        assertEquals("jev", entry.inputSnapshot.values["modelId"])
    }

    @Test
    fun noEntryWithoutAFreshQuoteButTheCycleKeepsRunning() {
        quotes.prices.clear()
        val e = engine()
        val report = e.cycle.run()
        assertEquals(0, count("select count(*) from trading_order"))
        assertTrue(report.failures.isEmpty())
        assertNotNull(JdbcEngineStatusStore(jdbc).find())
        assertNull(JdbcPositionRepository(jdbc).find(PaperBook.RULES, samsung))
        assertEquals(UUID.nameUUIDFromBytes("x".toByteArray()).toString().length, 36)
    }

    private fun storedJudgment(
        probability: String,
        threshold: String?,
    ) {
        val article = UUID.randomUUID()
        val published = java.sql.Timestamp.from(Instant.parse("2026-11-19T00:30:00Z"))
        val judged = java.sql.Timestamp.from(Instant.parse("2026-11-19T00:55:00Z"))
        jdbc.update(
            """insert into article (id, source_type, external_key, kind, title, summary, url, published_at, collected_at, language, backfill, target_priority)
               values (?, 'TEST', ?, 'NEWS', 't', 's', 'http://x', ?, ?, 'ko', false, 'NORMAL')""",
            article,
            "k-$article",
            published,
            published,
        )
        jdbc.update(
            """insert into judgment (id, article_id, target_symbol, target_market, model_id, prompt_version, verdict, probability, published_at, judged_at, late, backfill, threshold, withheld)
               values (?, ?, '005930', 'KR', 'jev', 'p1', 'POSITIVE', ?, ?, ?, false, false, ?, ?)""",
            UUID.randomUUID(),
            article,
            java.math.BigDecimal(probability),
            published,
            judged,
            threshold?.let { java.math.BigDecimal(it) },
            threshold?.let { java.math.BigDecimal(probability) < java.math.BigDecimal(it) },
        )
    }

    private fun cleanJudgments() {
        listOf("outcome", "judgment", "article_symbol", "article").forEach { jdbc.update("delete from $it") }
    }

    @Test
    fun theEngineDoesNotEnterOnAJudgmentTheAppRecordedAsWithheldOrOnAnOldRowWithoutTheRecord() {
        cleanJudgments()
        try {
            quotes.prices[samsung] = bd("106")
            // 판단 보류로 저장된 판정은 확률이 규칙의 0.8을 넘어도 사지 않는다.
            storedJudgment("0.90", "0.95")
            storedJudgment("0.99", null)
            val e = engine(ViewJudgmentSource(jdbc, "jev"))
            e.cycle.run()
            e.cycle.run()
            assertEquals(0, count("select count(*) from trading_order"))
            storedJudgment("0.85", "0.70")
            e.cycle.run()
            assertEquals(1, count("select count(*) from trading_order where kind = 'ENTRY'"))
        } finally {
            cleanJudgments()
        }
    }
}
