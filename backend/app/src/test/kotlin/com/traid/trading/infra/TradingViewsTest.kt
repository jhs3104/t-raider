package com.traid.trading.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.DbTest
import com.traid.trading.command.application.ThresholdRead
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.ThresholdSample
import com.traid.trading.infra.persistence.ViewIndexMembershipSource
import com.traid.trading.infra.persistence.ViewJudgmentSource
import com.traid.trading.infra.persistence.ViewWatchlistSource
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TradingViewsTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    private val source get() = ViewJudgmentSource(jdbc, "jev")

    private val asOf = Instant.parse("2026-11-19T01:00:00Z")
    private val from = asOf.minusSeconds(3600)

    @org.junit.jupiter.api.AfterEach
    fun after() = clean()

    @BeforeEach
    fun clean() {
        jdbc.update("delete from outcome")
        jdbc.update("delete from judgment")
        jdbc.update("delete from article_symbol")
        jdbc.update("delete from article_alias")
        jdbc.update("delete from article")
        jdbc.update("delete from indicator_observation")
        jdbc.update("delete from watchlist_item")
        jdbc.update("delete from index_constituent")
        jdbc.update("delete from index_constituent_set")
    }

    private fun ts(s: String) = Timestamp.from(Instant.parse(s))

    private fun judgment(
        id: String = UUID.randomUUID().toString(),
        symbol: String = "005930",
        model: String = "jev",
        verdict: String = "POSITIVE",
        probability: String = "0.9",
        published: String = "2026-11-19T00:30:00Z",
        judged: String = "2026-11-19T00:40:00Z",
        late: Boolean = false,
        backfill: Boolean = false,
        articleBackfill: Boolean = false,
        outcomeWithheld: Boolean? = null,
        outcomeActionable: Boolean? = null,
        withOutcome: Boolean = outcomeWithheld != null || outcomeActionable != null,
        threshold: String = "0.6",
        recorded: Boolean = true,
    ): String {
        val article = UUID.randomUUID()
        jdbc.update(
            """insert into article (id, source_type, external_key, kind, title, summary, url, published_at, collected_at, language, backfill, target_priority)
               values (?, 'TEST', ?, 'NEWS', 't', 's', 'http://x', ?, ?, 'ko', ?, 'NORMAL')""",
            article,
            "k-$article",
            ts(published),
            ts(published),
            articleBackfill,
        )
        jdbc.update(
            """insert into judgment (id, article_id, target_symbol, target_market, model_id, prompt_version, verdict, probability,
               published_at, judged_at, late, backfill, threshold, withheld) values (?, ?, ?, 'KR', ?, 'p1', ?, ?, ?, ?, ?, ?, ?, ?)""",
            UUID.fromString(id),
            article,
            symbol,
            model,
            verdict,
            BigDecimal(probability),
            ts(published),
            ts(judged),
            late,
            backfill,
            if (recorded) BigDecimal(threshold) else null,
            if (recorded) BigDecimal(probability) < BigDecimal(threshold) else null,
        )
        if (withOutcome) {
            jdbc.update(
                """insert into outcome (judgment_id, model_id, market, probability, withheld, late, reference_day, reference_price, evaluated_at, actionable)
                   values (?, ?, 'KR', ?, ?, ?, ?, 100, ?, ?)""",
                UUID.fromString(id),
                model,
                BigDecimal(probability),
                outcomeWithheld ?: false,
                late,
                java.sql.Date.valueOf("2026-11-19"),
                ts("2026-11-20T10:00:00Z"),
                outcomeActionable,
            )
        }
        return id
    }

    private fun id() = UUID.randomUUID().toString()

    private fun read() = source.judgments(from, asOf)

    @Test
    fun aQualifyingJudgmentIsReadWithAllFlagsOff() {
        val good = judgment(id())
        val j = read().single()
        assertEquals(good, j.id)
        assertEquals("005930", j.symbol.value)
        assertEquals(Market.KR, j.market)
        assertEquals(JudgmentDirection.POSITIVE, j.direction)
        assertTrue(!j.withheld && !j.late && !j.backfill && j.actionable)
    }

    @Test
    fun onlyThePrimaryModelIsRead() {
        judgment(id(), model = "kev")
        assertTrue(read().isEmpty())
    }

    @Test
    fun lateJudgmentsAreExcluded() {
        judgment(id(), late = true)
        assertTrue(read().isEmpty())
    }

    @Test
    fun backfillJudgmentsAreExcluded() {
        judgment(id(), backfill = true)
        judgment(id(), articleBackfill = true)
        assertTrue(read().isEmpty())
    }

    @Test
    fun withheldJudgmentsAreExcludedWithAndWithoutAnOutcome() {
        judgment(id(), probability = "0.5")
        judgment(id(), probability = "0.9", threshold = "0.95")
        assertTrue(read().isEmpty())
    }

    @Test
    fun judgmentsThatCouldNotBeActedOnAreExcluded() {
        judgment(id(), published = "2026-11-18T23:30:00Z", judged = "2026-11-19T00:10:00Z")
        judgment(id(), outcomeWithheld = false, outcomeActionable = false)
        assertTrue(read().isEmpty())
    }

    @Test
    fun anEvaluatedOutcomeOverridesTheConservativeActionableGuess() {
        judgment(
            id(),
            published = "2026-11-18T23:30:00Z",
            judged = "2026-11-19T00:10:00Z",
            outcomeWithheld = false,
            outcomeActionable = true,
        )
        assertEquals(1, read().size)
    }

    @Test
    fun marketWideJudgmentsAreExcluded() {
        judgment(id(), symbol = "")
        assertTrue(read().isEmpty())
    }

    @Test
    fun theWindowIsHonoured() {
        judgment(id(), judged = "2026-11-18T23:00:00Z")
        assertTrue(read().isEmpty())
    }

    @Test
    fun noLookAhead_aJudgmentDecidedAfterAsOfIsNotVisible() {
        val later = judgment(id(), judged = "2026-11-19T01:00:01Z")
        assertTrue(source.judgments(from, asOf).isEmpty())
        assertEquals(later, source.judgments(from, asOf.plusSeconds(1)).single().id)
    }

    @Test
    fun theNewsGateReadsEveryPrimaryJudgmentWithItsFlagsAndLeavesTheFilteringToTheGate() {
        val good = judgment(id(), verdict = "NEGATIVE")
        val late = judgment(id(), verdict = "NEGATIVE", late = true)
        val backfill = judgment(id(), verdict = "NEGATIVE", backfill = true)
        val articleBackfill = judgment(id(), verdict = "NEGATIVE", articleBackfill = true)
        val withheld = judgment(id(), verdict = "NEGATIVE", probability = "0.5")
        val notActionable = judgment(id(), verdict = "NEGATIVE", outcomeActionable = false)
        val oldRow = judgment(id(), verdict = "NEGATIVE", recorded = false)
        judgment(id(), verdict = "NEGATIVE", model = "kev")
        judgment(id(), verdict = "NEGATIVE", symbol = "")
        judgment(id(), verdict = "NEGATIVE", judged = "2026-11-19T01:00:01Z")

        val read = source.recentJudgments(from, asOf).associateBy { it.id }
        assertEquals(setOf(good, late, backfill, articleBackfill, withheld, notActionable, oldRow), read.keys)
        assertTrue(read.values.all { it.modelId == "jev" && it.direction == JudgmentDirection.NEGATIVE })
        assertTrue(read.getValue(good).let { !it.withheld && !it.late && !it.backfill })
        assertTrue(read.getValue(late).late)
        assertTrue(read.getValue(backfill).backfill)
        assertTrue(read.getValue(articleBackfill).backfill, "an article collected retroactively makes the judgment retroactive")
        assertTrue(read.getValue(withheld).withheld)
        assertFalse(read.getValue(notActionable).actionable)
        assertTrue(read.getValue(oldRow).withheld, "a row without a stored withheld flag counts as withheld")
    }

    @Test
    fun nasdaqChangeIsTheLatestReadingAtOrBeforeAsOfAsPercent() {
        fun obs(
            at: String,
            rate: String,
            id: String = "global:NASDAQ100",
        ) = jdbc.update(
            "insert into indicator_observation (indicator_id, observed_at, observed_value, change_rate, source) values (?, ?, 1, ?, 't')",
            id,
            ts(at),
            BigDecimal(rate),
        )
        obs("2026-11-19T00:00:00Z", "-0.0120")
        obs("2026-11-19T05:00:00Z", "0.0500")
        obs("2026-11-18T00:00:00Z", "0.0010", id = "global:VIX")
        assertNull(source.nasdaqChangePct(Instant.parse("2026-11-18T23:00:00Z")))
        val r = assertNotNull(source.nasdaqChangePct(asOf))
        assertEquals(0, BigDecimal("-1.2").compareTo(r.value))
        assertEquals(Instant.parse("2026-11-19T00:00:00Z"), r.observedAt)
        assertEquals(0, BigDecimal("5").compareTo(source.nasdaqChangePct(Instant.parse("2026-11-19T06:00:00Z"))!!.value))
    }

    @Test
    fun watchlistIsReadFromTheView() {
        jdbc.update(
            "insert into watchlist_item (symbol, market, name, added_at) values ('005930', 'KR', '삼성전자', ?)",
            ts("2026-11-01T00:00:00Z"),
        )
        val w = ViewWatchlistSource(jdbc).watchlist().single()
        assertEquals("005930", w.symbol.value)
        assertEquals(Market.KR, w.market)
    }

    @Test
    fun earliestReferenceTimeFollowsTheSession() {
        assertEquals(
            Instant.parse("2026-11-19T00:00:00Z"),
            ViewJudgmentSource.earliestReferenceTime(Market.KR, Instant.parse("2026-11-18T23:30:00Z")),
        )
        assertEquals(
            Instant.parse("2026-11-19T06:30:00Z"),
            ViewJudgmentSource.earliestReferenceTime(Market.KR, Instant.parse("2026-11-19T00:30:00Z")),
        )
        assertEquals(
            Instant.parse("2026-11-20T00:00:00Z"),
            ViewJudgmentSource.earliestReferenceTime(Market.KR, Instant.parse("2026-11-19T08:00:00Z")),
        )
    }

    @Test
    fun theThresholdAppliedAtJudgmentTimeDecidesAndAnOldRowIsNeverTraded() {
        val held = judgment(id(), probability = "0.65", threshold = "0.7")
        val taken = judgment(id(), probability = "0.75", threshold = "0.7")
        judgment(id(), probability = "0.99", recorded = false)
        val ids = read().map { it.id }
        assertEquals(listOf(taken), ids)
        assertTrue(held !in ids)
        val row = jdbc.queryForMap("select withheld, threshold from trading_judgment_v where judgment_id = ?", UUID.fromString(held))
        assertEquals(true, row["withheld"])
        assertEquals(0, BigDecimal("0.7").compareTo(row["threshold"] as BigDecimal))
    }

    private fun newest(modelId: String): BigDecimal? {
        val r = source.read(modelId) as ThresholdRead.Samples
        return ThresholdSample.newest(r.published, r.latestJudged)?.value
    }

    @Test
    fun thePrimaryModelThresholdIsTheNewerOfTheAppsTableAndTheLatestJudgment() {
        jdbc.update("delete from judgment_threshold")
        assertNull(newest("jev"))
        judgment(id(), threshold = "0.7", judged = "2026-11-19T00:10:00Z")
        judgment(id(), threshold = "0.8", judged = "2026-11-19T00:20:00Z")
        assertEquals(0, BigDecimal("0.8").compareTo(newest("jev")))
        jdbc.update("insert into judgment_threshold (model_id, threshold, updated_at) values ('jev', 0.75, current_timestamp)")
        assertEquals(0, BigDecimal("0.75").compareTo(newest("jev")))
        jdbc.update("update judgment_threshold set updated_at = '2026-11-19T00:15:00Z'")
        assertEquals(0, BigDecimal("0.8").compareTo(newest("jev")))
        jdbc.update("delete from judgment_threshold")
    }

    @Test
    fun aReadErrorIsReportedAsFailedNotAsUnknown() {
        val broken = io.mockk.mockk<org.springframework.jdbc.core.JdbcTemplate>()
        io.mockk.every { broken.query(any<String>(), any<org.springframework.jdbc.core.RowMapper<Any>>(), *anyVararg()) } throws
            IllegalStateException("db down")
        assertTrue(ViewJudgmentSource(broken, "jev").read("jev") is ThresholdRead.Failed)
    }

    private fun constituent(
        index: String,
        symbol: String,
        weight: Double = 1.0,
    ) = jdbc.update(
        "insert into index_constituent (index_id, symbol, name, sector, weight) values (?, ?, ?, 'x', ?)",
        index,
        symbol,
        "n$symbol",
        weight,
    )

    private fun constituentSet(
        index: String,
        refreshedAt: String,
    ) = jdbc.update(
        "insert into index_constituent_set (index_id, source, as_of, refreshed_at) values (?, 'src', '2026-11-18', ?)",
        index,
        ts(refreshedAt),
    )

    @Test
    fun indexMembersAreReadFromTheContractViewWithMarketsAndFreshness() {
        constituentSet("SP500", "2026-11-17T22:40:00Z")
        constituentSet("KOSPI200", "2026-11-18T22:40:00Z")
        constituent("SP500", "AAPL", 6.5)
        constituent("SP500", "BRK.B", 1.6)
        constituent("KOSPI200", "005930", 20.0)
        constituent("KOSPI200", "5930", 1.0)
        constituent("SP500", "BAD TICKER!", 1.0)
        val m = ViewIndexMembershipSource(jdbc).read()
        assertNotNull(m.member(Market.US, Symbol("AAPL")))
        assertNotNull(m.member(Market.US, Symbol("BRK.B")))
        assertNotNull(m.member(Market.KR, Symbol("005930")))
        assertEquals(2, m.members(Market.US).size)
        assertEquals(1, m.members(Market.KR).size)
        val now = Instant.parse("2026-11-19T01:00:00Z")
        val age = java.time.Duration.ofDays(14)
        assertTrue(m.assess(Market.US, now, age).usable)
        assertEquals(Instant.parse("2026-11-17T22:40:00Z"), m.assess(Market.US, now, age).refreshedAt)
        assertFalse(m.assess(Market.US, now.plus(java.time.Duration.ofDays(30)), age).usable)
    }

    @Test
    fun constituentsWithoutASetRowAndUnsourcedIndexesAreNotInTheView() {
        constituent("SP500", "AAPL")
        constituentSet("DOW30", "2026-11-18T00:00:00Z")
        constituent("DOW30", "NVDA")
        val m = ViewIndexMembershipSource(jdbc).read()
        assertTrue(m.members(Market.US).isEmpty())
        assertFalse(m.assess(Market.US, Instant.parse("2026-11-19T01:00:00Z"), java.time.Duration.ofDays(14)).usable)
        assertEquals(0, jdbc.queryForObject("select count(*) from trading_index_member_v", Int::class.java))
    }

    @Test
    fun nasdaq100IsInTheViewAsUsMembersWithItsOwnFreshness() {
        constituentSet("SP500", "2026-11-17T22:40:00Z")
        constituentSet("NASDAQ100", "2026-10-01T00:00:00Z")
        constituent("SP500", "AAPL", 6.5)
        jdbc.update("insert into index_constituent (index_id, symbol, name, sector, weight) values ('NASDAQ100', 'PDD', 'PDD', '-', null)")
        jdbc.update(
            "insert into index_constituent (index_id, symbol, name, sector, weight) values ('NASDAQ100', 'AAPL', 'Apple', '-', null)",
        )
        val m = ViewIndexMembershipSource(jdbc).read()
        val now = Instant.parse("2026-11-19T01:00:00Z")
        val age = java.time.Duration.ofDays(14)
        assertNotNull(m.member(Market.US, Symbol("PDD")))
        val a = m.assess(Market.US, now, age)
        assertTrue(a.usable)
        assertTrue(a.reason!!.contains("NASDAQ100"))
        val fresh = m.fresh(now, age)
        assertNotNull(fresh.member(Market.US, Symbol("AAPL")))
        assertEquals(null, fresh.member(Market.US, Symbol("PDD")))
    }

    @Test
    fun onlyTheNasdaq100SetBeingFreshStillMakesItsMembersUsable() {
        constituentSet("SP500", "2026-10-01T00:00:00Z")
        constituentSet("NASDAQ100", "2026-11-17T22:00:00Z")
        constituent("SP500", "JPM", 1.0)
        jdbc.update("insert into index_constituent (index_id, symbol, name, sector, weight) values ('NASDAQ100', 'PDD', 'PDD', '-', null)")
        val m = ViewIndexMembershipSource(jdbc).read()
        val now = Instant.parse("2026-11-19T01:00:00Z")
        val age = java.time.Duration.ofDays(14)
        assertTrue(m.assess(Market.US, now, age).usable)
        val fresh = m.fresh(now, age)
        assertNotNull(fresh.member(Market.US, Symbol("PDD")))
        assertEquals(null, fresh.member(Market.US, Symbol("JPM")))
    }

    @Test
    fun aSymbolInBothUsIndexesKeepsTheSp500RowWithItsWeightWhateverTheRowOrder() {
        constituentSet("SP500", "2026-11-17T22:00:00Z")
        constituentSet("NASDAQ100", "2026-11-17T22:00:00Z")
        constituent("SP500", "AAPL", 6.5)
        constituent("SP500", "MSFT", 6.0)
        jdbc.update(
            "insert into index_constituent (index_id, symbol, name, sector, weight) values ('NASDAQ100', 'AAPL', 'Apple N', '-', null)",
        )
        jdbc.update("insert into index_constituent (index_id, symbol, name, sector, weight) values ('NASDAQ100', 'PDD', 'PDD', '-', null)")
        val m = ViewIndexMembershipSource(jdbc).read()
        val aapl = m.member(Market.US, Symbol("AAPL"))!!
        assertEquals("SP500", aapl.indexId)
        assertEquals(6.5, aapl.weight)
        assertEquals("nAAPL", aapl.name)
        assertEquals(null, m.member(Market.US, Symbol("PDD"))!!.weight)
        val rules =
            com.traid.trading.command.domain.vo
                .RuleSet("v", "jev")
        val sel =
            com.traid.trading.command.domain.service.CandidateSelectorService.selectByWeight(
                rules,
                m,
                Instant.parse("2026-11-19T01:00:00Z"),
                limit = 30,
            )
        assertEquals(listOf("AAPL", "MSFT", "PDD"), sel.candidates.map { it.symbol.value })
    }
}
