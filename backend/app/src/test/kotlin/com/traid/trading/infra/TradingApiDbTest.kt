package com.traid.trading.infra

import com.traid.evaluation.query.GoLiveSampleQuery
import com.traid.support.DbTest
import com.traid.trading.command.application.KillSwitchUseCase
import com.traid.trading.query.GoLiveGateQuery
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

/** app의 실제 배선(조회, 비상 정지 쓰기, 통과 기준)을 내장 PostgreSQL 위에서 확인한다. */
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
        ).forEach { jdbc.update("delete from $it") }
        // 마이그레이션이 채우는 줄을 되돌려 놓는다(줄이 없으면 전체 정지다).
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
        scoredJudgment("0.020") // 포함
        scoredJudgment("0.010", symbol = "000660") // 포함
        scoredJudgment("0.050", probability = "0.7") // 확률 미달
        scoredJudgment("0.050", model = "kev") // 다른 모델
        scoredJudgment("0.050", withheld = true)
        scoredJudgment("0.050", late = true)
        scoredJudgment("0.050", actionable = false)
        scoredJudgment("0.050", actionable = null)
        scoredJudgment("0.050", backfill = true) // 판정 쪽이 소급이라고 말하면 뺀다
        // 판정을 찾을 수 없는 결과 행(소급인지 종목이 무엇인지 모른다)도 표본에서 뺀다.
        jdbc.update(
            """insert into outcome (judgment_id, model_id, market, probability, withheld, late, reference_day, reference_price, excess_5d, hit_5d, evaluated_at, actionable)
               values (?, 'jev', 'KR', 0.9, false, false, ?, 100, 0.05, true, now(), true)""",
            UUID.randomUUID(),
            java.sql.Date.valueOf("2026-11-10"),
        )
        val s = samples.primaryModelSample("jev", BigDecimal("0.8"), BigDecimal("0.3"), BigDecimal("0.5"))
        assertEquals(2, s.scored)
        assertEquals(2, s.distinctSymbols)
        // (0.020 - 0.003 + 0.010 - 0.003) / 2 = 0.012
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
                "paper_days",
                "paper_closed_trades",
                "paper_net_pnl",
                "orders_without_record",
                "kill_switch_drill",
                "broker_protective_orders",
                "user_switch",
            ),
            ids,
        )
        assertEquals(false, g.allMet)
        assertTrue(g.criteria.none { it.met })
        // 사람이 확인하는 항목은 숫자가 없고 met=false다.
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
}
