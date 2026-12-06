package com.traid.trading.infra

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.support.DbTest
import com.traid.trading.command.application.KillSwitchUseCase
import com.traid.trading.query.GoLiveGateQuery
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.TradingQuery
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TradingApiDbTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var query: TradingQuery

    @Autowired lateinit var killSwitch: KillSwitchUseCase

    @Autowired lateinit var gate: GoLiveGateQuery

    @Autowired lateinit var samples: GoLiveSampleQuery

    @BeforeEach
    @AfterEach
    fun clean() {
        listOf(
            "outcome",
            "judgment",
            "article_symbol",
            "article_alias",
            "article",
            "trading_kill_switch",
            "trading_engine_status",
            "trading_order",
            "trading_closed_trade",
            "trading_position",
            "trading_daily_ledger",
        ).forEach { jdbc.update("delete from $it") }
        jdbc.update(
            "insert into trading_kill_switch (id, level, reason, changed_at, changed_by) values (1, 'NONE', 'test', current_timestamp, 'test')",
        )
    }

    @Test
    fun aMissingKillSwitchRowReadsAsHalt() {
        jdbc.update("delete from trading_kill_switch")
        val s = query.status()
        assertEquals("HALT", s.killLevel)
        assertEquals("unreadable", s.killSwitchSource)
        assertTrue(s.killSwitchReason!!.contains("missing"))
    }

    @Test
    fun theMigrationSeedsTheKillSwitchRow() {
        assertEquals(
            1,
            jdbc.queryForObject("select count(*) from flyway_schema_history where version = '19' and success = true", Int::class.java),
        )
    }

    @Test
    fun killSwitchWrittenByTheApiIsReadBackWithLevelAndSource() {
        assertEquals("NONE", query.status().killLevel)
        killSwitch.pauseEntries()
        query.status().let {
            assertEquals("PAUSE_ENTRIES", it.killLevel)
            assertEquals("db", it.killSwitchSource)
            assertTrue(it.killSwitchStopped)
        }
        killSwitch.halt()
        assertEquals("HALT", query.status().killLevel)
        killSwitch.resume()
        assertEquals("NONE", query.status().killLevel)
        assertNull(query.status().killSwitchSource)
    }

    @Test
    fun statusWithoutAnEngineHasNoHeartbeat() {
        val s = query.status()
        assertNull(s.heartbeatAt)
        assertEquals(false, s.engineAlive)
    }

    private fun scoredJudgment(
        excess: String,
        probability: String = "0.9",
        model: String = "jev",
        withheld: Boolean = false,
        late: Boolean = false,
        actionable: Boolean? = true,
        backfill: Boolean = false,
        symbol: String = "005930",
    ) {
        val article = UUID.randomUUID()
        val id = UUID.randomUUID()
        val t = Timestamp.from(Instant.parse("2026-11-10T00:00:00Z"))
        jdbc.update(
            """insert into article (id, source_type, external_key, kind, title, summary, url, published_at, collected_at, language, backfill, target_priority)
               values (?, 'TEST', ?, 'NEWS', 't', 's', 'http://x', ?, ?, 'ko', false, 'NORMAL')""",
            article,
            "k-$article",
            t,
            t,
        )
        jdbc.update(
            """insert into judgment (id, article_id, target_symbol, target_market, model_id, prompt_version, verdict, probability, published_at, judged_at, late, backfill)
               values (?, ?, ?, 'KR', ?, 'p1', 'POSITIVE', ?, ?, ?, ?, ?)""",
            id,
            article,
            symbol,
            model,
            BigDecimal(probability),
            t,
            t,
            late,
            backfill,
        )
        jdbc.update(
            """insert into outcome (judgment_id, model_id, market, probability, withheld, late, reference_day, reference_price, excess_5d, hit_5d, evaluated_at, actionable)
               values (?, ?, 'KR', ?, ?, ?, ?, 100, ?, true, ?, ?)""",
            id,
            model,
            BigDecimal(probability),
            withheld,
            late,
            java.sql.Date.valueOf("2026-11-10"),
            BigDecimal(excess),
            t,
            actionable,
        )
    }

    @Test
    fun theGoLiveSampleCountsOnlyQualifyingScoredJudgmentsAndSubtractsCosts() {
        scoredJudgment("0.020")
        scoredJudgment("0.010", symbol = "000660")
        scoredJudgment("0.050", probability = "0.7")
        scoredJudgment("0.050", model = "kev")
        scoredJudgment("0.050", withheld = true)
        scoredJudgment("0.050", late = true)
        scoredJudgment("0.050", actionable = false)
        scoredJudgment("0.050", actionable = null)
        scoredJudgment("0.050", backfill = true)
        jdbc.update(
            """insert into outcome (judgment_id, model_id, market, probability, withheld, late, reference_day, reference_price, excess_5d, hit_5d, evaluated_at, actionable)
               values (?, 'jev', 'KR', 0.9, false, false, ?, 100, 0.05, true, now(), true)""",
            UUID.randomUUID(),
            java.sql.Date.valueOf("2026-11-10"),
        )
        val s = samples.primaryModelSample("jev", BigDecimal("0.8"), BigDecimal("0.3"), BigDecimal("0.5"))
        assertEquals(2, s.scored)
        assertEquals(2, s.distinctSymbols)
        assertEquals(0, BigDecimal("0.012").compareTo(s.meanNetExcess5d))
        assertNotNull(s.ci95LowerNetExcess5d)
        assertTrue(s.ci95LowerNetExcess5d!! < s.meanNetExcess5d!!)
    }

    @Test
    fun theGateListsEveryCriterionAndNothingIsMetOnAnEmptyDatabase() {
        val g = gate.gate()
        val ids = g.criteria.map { it.id }
        assertEquals(
            listOf(
                "model_check_gate",
                "judgment_sample_size",
                "judgment_net_excess_mean",
                "judgment_net_excess_ci_lower",
                "opinion_sample_size",
                "opinion_net_excess_mean",
                "opinion_net_excess_ci_lower",
                "entry_measurement:entry.breakout",
                "entry_measurement:entry.pullback",
                "paper_days",
                "paper_closed_trades",
                "paper_net_pnl",
                "orders_without_record",
                "kill_switch_drill",
                "broker_protective_orders",
                "team_book_paper_only",
                "user_switch",
            ),
            ids,
        )
        assertEquals(false, g.allMet)
        assertTrue(g.criteria.none { it.met })
        assertTrue(g.criteria.filter { it.id.startsWith("entry_measurement:") }.all { it.required }, "ADR-0035 2b")
        val manual = g.criteria.filter { it.unit == "manual" }
        assertEquals(3, manual.size)
        assertTrue(manual.all { !it.met && it.current == null })
        assertEquals(
            300,
            g.criteria
                .first { it.id == "judgment_sample_size" }
                .target!!
                .toInt(),
        )
        assertEquals(
            28,
            g.criteria
                .first { it.id == "paper_days" }
                .target!!
                .toInt(),
        )
        assertEquals(
            30,
            g.criteria
                .first { it.id == "paper_closed_trades" }
                .target!!
                .toInt(),
        )
    }

    private fun bookRows(
        book: String,
        id: String,
        symbol: String,
    ) {
        val t = Timestamp.from(Instant.parse("2026-12-01T01:00:00Z"))
        jdbc.update(
            """insert into trading_order (id, book, mode, kind, rule_id, symbol, market, side, quantity, limit_price, last_price_at_decision,
               input_snapshot, limits_state, status, created_at, updated_at, rules_version, rules_hash)
               values (?, ?, 'PAPER', 'ENTRY', 'entry.breakout', ?, 'KR', 'BUY', 3, 100, 100, ?, ?, 'FILLED', ?, ?, 'v1', 'h')""",
            id,
            book,
            symbol,
            """{"at":"2026-12-01T01:00:00Z","values":{"k":"v"},"judgmentIds":[],"agentMessageIds":[]}""",
            """{"date":"2026-12-01","ordersToday":0,"maxOrdersPerDay":10,"realizedPnlKrw":"0","dailyLossKrw":"30000","holdings":0,""" +
                """"maxHoldings":5,"symbolExposureKrw":"0","perSymbolMaxKrw":"500000","buysHalted":false}""",
            t,
            t,
        )
        jdbc.update(
            """insert into trading_position (book, symbol, market, quantity, avg_cost, entry_fee, opened_at, entry_rule_id, entry_order_id,
               initial_quantity, realized_native) values (?, ?, 'KR', 3, 100, 0, ?, 'entry.breakout', ?, 3, 0)""",
            book,
            symbol,
            t,
            id,
        )
        jdbc.update(
            """insert into trading_closed_trade (id, book, symbol, market, quantity, entry_price, exit_price, entry_at, exit_at, entry_rule_id,
               exit_rule_id, net_pnl_krw) values (?, ?, ?, 'KR', 1, 100, 90, ?, ?, 'entry.breakout', 'exit.stop_loss', -10)""",
            "t-$id",
            book,
            symbol,
            t,
            t,
        )
    }

    @Test
    fun theReadSideDefaultsToTheRulesBookAndServesTheTeamBookOnRequest() {
        bookRows("RULES", "r-1", "005930")
        bookRows("TEAM", "t-1", "000660")
        bookRows("TEAM", "t-2", "035420")

        assertEquals(listOf("005930"), query.positions(PaperBookView.RULES).map { it.symbol })
        assertEquals(listOf("000660", "035420"), query.positions(PaperBookView.TEAM).map { it.symbol }.sorted())
        assertTrue(query.positions(PaperBookView.TEAM).all { it.book == PaperBookView.TEAM })
        assertEquals(listOf("r-1"), query.orders(50, PaperBookView.RULES).map { it.id })
        assertEquals(setOf("t-1", "t-2"), query.orders(50, PaperBookView.TEAM).map { it.id }.toSet())
        assertEquals(PaperBookView.TEAM, query.order("t-1")!!.book)
        assertEquals(1, query.closedTrades(PaperBookView.RULES).size)
        assertEquals(2, query.closedTrades(PaperBookView.TEAM).size)
        assertEquals(1, query.limitsToday(PaperBookView.RULES).holdings)
        assertEquals(2, query.limitsToday(PaperBookView.TEAM).holdings)
        assertEquals(PaperBookView.TEAM, query.limitsToday(PaperBookView.TEAM).book)
        assertEquals(1, query.paperStats(PaperBookView.RULES).ordersTotal)
        assertEquals(1, query.paperStats(PaperBookView.RULES).closedTrades)
        assertEquals(2, query.paperStats(PaperBookView.TEAM).ordersTotal)
    }

    @Test
    fun theGoLiveGateCountsOnlyTheRulesBook() {
        bookRows("TEAM", "t-1", "000660")
        val trades = gate.gate().criteria.first { it.id == "paper_closed_trades" }
        assertEquals(0, trades.current!!.toInt())
    }
}
