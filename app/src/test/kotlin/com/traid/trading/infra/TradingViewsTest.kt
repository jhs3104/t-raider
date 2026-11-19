package com.traid.trading.infra

import com.traid.common.Market
import com.traid.support.DbTest
import com.traid.trading.command.domain.JudgmentDirection
import com.traid.trading.infra.views.ViewJudgmentSource
import com.traid.trading.infra.views.ViewWatchlistSource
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

/** 계약 뷰(trading_*_v) 위의 읽기. 시점 기준과 필터 하나하나를 증명한다. */
class TradingViewsTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    private val source get() = ViewJudgmentSource(jdbc, "jev", BigDecimal("0.6"))

    // 2026-11-19 목요일. 10:00 KST = 01:00Z. 국내 정규장은 00:00Z~06:30Z.
    private val asOf = Instant.parse("2026-11-19T01:00:00Z")
    private val from = asOf.minusSeconds(3600)

    @org.junit.jupiter.api.AfterEach
    fun after() = clean()

    @BeforeEach
    fun clean() {
        jdbc.update("delete from outcome")
        jdbc.update("delete from judgment")
        jdbc.update("delete from article_symbol")
        jdbc.update("delete from article")
        jdbc.update("delete from indicator_observation")
        jdbc.update("delete from watchlist_item")
    }

    private fun ts(s: String) = Timestamp.from(Instant.parse(s))

    private fun judgment(
        id: String = UUID.randomUUID().toString(),
        symbol: String = "005930",
        model: String = "jev",
        verdict: String = "POSITIVE",
        probability: String = "0.9",
        // 장중(09:30 KST)에 나온 기사: 가장 이른 기준 가격 시각은 그날 종가(06:30Z)다.
        published: String = "2026-11-19T00:30:00Z",
        judged: String = "2026-11-19T00:40:00Z",
        late: Boolean = false,
        backfill: Boolean = false,
        articleBackfill: Boolean = false,
        outcomeWithheld: Boolean? = null,
        outcomeActionable: Boolean? = null,
        withOutcome: Boolean = outcomeWithheld != null || outcomeActionable != null,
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
               published_at, judged_at, late, backfill) values (?, ?, ?, 'KR', ?, 'p1', ?, ?, ?, ?, ?, ?)""",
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
        judgment(id(), probability = "0.5") // 결과 없음: 확률이 기준값보다 낮다
        judgment(id(), probability = "0.9", outcomeWithheld = true, outcomeActionable = true) // 결과가 보류라고 말한다
        assertTrue(read().isEmpty())
    }

    @Test
    fun judgmentsThatCouldNotBeActedOnAreExcluded() {
        // 장 시작 전(08:30 KST) 기사 -> 기준 가격은 09:00 시가(00:00Z). 00:10Z에 끝난 판정은 시가 뒤다.
        judgment(id(), published = "2026-11-18T23:30:00Z", judged = "2026-11-19T00:10:00Z")
        // 결과가 매매 가능하지 않다고 말한다.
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
        judgment(id(), judged = "2026-11-18T23:00:00Z") // 창보다 이전
        assertTrue(read().isEmpty())
    }

    @Test
    fun noLookAhead_aJudgmentDecidedAfterAsOfIsNotVisible() {
        val later = judgment(id(), judged = "2026-11-19T01:00:01Z")
        assertTrue(source.judgments(from, asOf).isEmpty())
        assertEquals(later, source.judgments(from, asOf.plusSeconds(1)).single().id)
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
        obs("2026-11-19T05:00:00Z", "0.0500") // asOf 이후: 보이면 안 된다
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
        // 장 시작 전 -> 그날 시가, 장중 -> 그날 종가, 마감 뒤 -> 다음 날 시가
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
    fun theWithholdThresholdOfTheModelDecidesWhenThereIsNoOutcome() {
        judgment(id(), probability = "0.9") // 결과 없음
        assertEquals(1, ViewJudgmentSource(jdbc, "jev", BigDecimal("0.6")).judgments(from, asOf).size)
        // 모델별 기준값이 0.95이면 0.9는 판단 보류다. 전역 기본값 0.6으로는 놓친다.
        assertTrue(ViewJudgmentSource(jdbc, "jev", BigDecimal("0.95")).judgments(from, asOf).isEmpty())
    }
}
