package com.traid.trading.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.DbTest
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.NewsGateBlock
import com.traid.trading.command.domain.vo.NewsGateBlockedCandidate
import com.traid.trading.command.domain.vo.NewsGateEvidence
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.Side
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ADR-0035 3단계. 뉴스 관문에 막힌 후보는 trading_news_gate_block에 한 번씩 남는다(설계 6절). */
class NewsGateBlockStoreTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    private val t0 = Instant.parse("2026-11-19T01:00:00Z")
    private val wed = LocalDate.of(2026, 11, 18)
    private val store get() = JdbcNewsGateBlockStore(jdbc) { RulesFingerprint("2026-12-05.2", "hash-1") }

    @BeforeEach
    fun clean() {
        jdbc.update("delete from trading_news_gate_block")
    }

    private fun bd(s: String) = BigDecimal(s)

    private fun intent(
        ruleId: String = "entry.pullback",
        symbol: String = "005930",
    ) = OrderIntent(
        PaperBook.RULES,
        ruleId,
        OrderKind.ENTRY,
        Symbol(symbol),
        Market.KR,
        Side.BUY,
        7,
        bd("8300"),
        bd("8300"),
        bd("58100"),
        InputSnapshot(
            t0,
            mapOf("path" to "pullback", "hitId" to "pullback:$symbol:2026-11-18", "stopPrice" to "8000", "targetPrice" to "8800"),
        ),
    )

    private fun judgmentBlock(
        at: Instant = t0,
        ruleId: String = "entry.pullback",
        judgmentId: String = "11111111-1111-1111-1111-111111111111",
        barDate: LocalDate = wed,
        symbol: String = "005930",
    ) = NewsGateBlock(
        at,
        intent(ruleId, symbol),
        barDate,
        Rejection.NEWS_NEGATIVE,
        NewsGateEvidence(judgmentId, "jev", null, bd("0.91"), t0.minusSeconds(3600)),
        "2026-12-05.2",
    )

    private fun rows() = jdbc.queryForList("select * from trading_news_gate_block order by blocked_at, entry_rule_id")

    @Test
    fun aBlockedCandidateIsStoredWithItsReasonEvidencePlanAndRules() {
        store.record(judgmentBlock())
        val row = rows().single()
        assertEquals(Timestamp.from(t0).toInstant(), (row["blocked_at"] as Timestamp).toInstant())
        assertEquals("KR", row["market"])
        assertEquals("005930", row["symbol"])
        assertEquals("entry.pullback", row["entry_rule_id"])
        assertEquals(wed, (row["bar_date"] as java.sql.Date).toLocalDate())
        assertEquals("pullback:005930:2026-11-18", row["signal_id"])
        assertEquals("news_negative", row["reason"])
        assertEquals("11111111-1111-1111-1111-111111111111", row["judgment_id"])
        assertNull(row["opinion_id"])
        assertEquals("jev", row["model_id"])
        assertNull(row["prompt_version"], "trading_judgment_v has no prompt version")
        assertEquals(0, bd("0.91").compareTo(row["probability"] as BigDecimal))
        assertEquals(t0.minusSeconds(3600), (row["decided_at"] as Timestamp).toInstant())
        assertEquals(0, bd("8300").compareTo(row["limit_price"] as BigDecimal))
        assertEquals(0, bd("8300").compareTo(row["last_price"] as BigDecimal))
        assertEquals(7, row["quantity"])
        val snapshot = row["input_snapshot"] as String
        assertTrue("\"stopPrice\":\"8000\"" in snapshot && "\"targetPrice\":\"8800\"" in snapshot, snapshot)
        assertEquals("2026-12-05.2", row["rules_version"])
        assertEquals("hash-1", row["rules_hash"])
    }

    @Test
    fun theSameCandidateIsStoredOnlyOnceAndKeepsTheFirstBlock() {
        store.record(judgmentBlock(t0))
        store.record(judgmentBlock(t0.plusSeconds(10), judgmentId = UUID.randomUUID().toString()))
        store.record(judgmentBlock(t0.plusSeconds(20), ruleId = "entry.breakout"))
        assertEquals(1, rows().size, "one row per market, symbol and completed bar, whatever the path")
        assertEquals(t0, (rows().single()["blocked_at"] as Timestamp).toInstant())
        assertEquals("entry.pullback", rows().single()["entry_rule_id"])

        store.record(judgmentBlock(t0.plusSeconds(86_400), barDate = wed.plusDays(1)))
        assertEquals(2, rows().size, "another bar is another candidate")
    }

    @Test
    fun theStoredBlocksAreReadBackForTheCandidateSymbols() {
        store.record(judgmentBlock())
        store.record(judgmentBlock(barDate = wed.minusDays(1)))
        store.record(judgmentBlock(symbol = "000660"))
        val read = store.blocked(listOf(Symbol("005930")))
        assertEquals(
            setOf(
                NewsGateBlockedCandidate(Market.KR, Symbol("005930"), wed, Rejection.NEWS_NEGATIVE),
                NewsGateBlockedCandidate(Market.KR, Symbol("005930"), wed.minusDays(1), Rejection.NEWS_NEGATIVE),
            ),
            read.toSet(),
        )
        assertTrue(store.blocked(emptyList()).isEmpty())
    }

    @Test
    fun aDifferentlyWrittenCodeIsTheSameCandidate() {
        store.record(judgmentBlock(symbol = "A005930"))
        store.record(judgmentBlock(t0.plusSeconds(10), symbol = "005930"))
        assertEquals("005930", rows().single()["symbol"])
        assertEquals(
            listOf(NewsGateBlockedCandidate(Market.KR, Symbol("005930"), wed, Rejection.NEWS_NEGATIVE)),
            store.blocked(listOf(Symbol("A005930"))),
        )
    }

    @Test
    fun anOpinionBlockKeepsTheOpinionIdAndItsPromptVersion() {
        store.record(
            NewsGateBlock(
                t0,
                intent(),
                wed,
                Rejection.OPINION_SELL,
                NewsGateEvidence("op-1", "ollama:qwen3:30b", "opinion-v3", bd("0.85"), t0.minusSeconds(60)),
                "2026-12-05.2",
            ),
        )
        val row = rows().single()
        assertEquals("opinion_sell", row["reason"])
        assertEquals("op-1", row["opinion_id"])
        assertNull(row["judgment_id"])
        assertEquals("ollama:qwen3:30b", row["model_id"])
        assertEquals("opinion-v3", row["prompt_version"])
    }

    @Test
    fun theTableRefusesAReasonWithoutItsOwnEvidence() {
        assertFailsWith<DataIntegrityViolationException> {
            jdbc.update(
                """insert into trading_news_gate_block (id, blocked_at, market, symbol, entry_rule_id, bar_date, reason, opinion_id, model_id,
                   probability, decided_at, limit_price, last_price, quantity, input_snapshot, rules_version, rules_hash)
                   values ('x', ?, 'KR', '005930', 'entry.pullback', ?, 'news_negative', 'op-1', 'jev', 0.9, ?, 1, 1, 1, '{}', 'v', 'h')""",
                Timestamp.from(t0),
                java.sql.Date.valueOf(wed),
                Timestamp.from(t0),
            )
        }
        assertFailsWith<DataIntegrityViolationException> {
            jdbc.update(
                """insert into trading_news_gate_block (id, blocked_at, market, symbol, entry_rule_id, bar_date, reason, judgment_id, model_id,
                   probability, decided_at, limit_price, last_price, quantity, input_snapshot, rules_version, rules_hash)
                   values ('y', ?, 'KR', '005930', 'entry.pullback', ?, 'market_trend_down', 'j', 'jev', 0.9, ?, 1, 1, 1, '{}', 'v', 'h')""",
                Timestamp.from(t0),
                java.sql.Date.valueOf(wed),
                Timestamp.from(t0),
            )
        }
    }
}
