package com.traid.trading.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.TeamAction
import com.traid.trading.command.domain.vo.TeamDecisionInput
import com.traid.trading.infra.persistence.ViewTeamDecisionSource
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.sql.Date
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * agent 컨텍스트의 team_decision 표에 줄을 직접 넣는다(ADR-0037 3단계의 뷰 시험용). 표는 넣기만 하므로(PostgreSQL 트리거)
 * 테스트마다 새 ID를 쓰고, 읽은 결과는 이 도우미가 넣은 결정만 본다.
 */
class TeamDecisionRows(
    private val jdbc: JdbcTemplate,
    /** PostgreSQL은 jsonb 열이라 "cast(? as jsonb)", H2는 문자열 열이라 "?"다. */
    private val json: String,
) {
    data class Item(
        val seq: Int,
        val symbol: String,
        val action: String,
        val weight: String = "0.5",
        val stop: String? = null,
        val target: String? = null,
        val holdingDays: Int = 5,
        val market: String? = null,
    )

    private val mine = mutableSetOf<String>()

    fun decision(
        created: Instant,
        validUntil: Instant,
        items: List<Item>,
        status: String = "ACCEPTED",
        budgetExceeded: Boolean = false,
        market: String = "KR",
    ): String {
        val meeting = UUID.randomUUID()
        jdbc.update(
            """insert into team_meeting (id, market, session_date, slot, model_id, max_rounds, max_calls, max_duration_seconds, agenda_pool,
               started_at) values (?, 'KR', ?, 'PRE_OPEN', 'ollama:qwen3:30b', 6, 40, 1200, '005930', ?)""",
            meeting,
            Date.valueOf(LocalDate.of(3000, 1, 1).plusDays(DAYS.incrementAndGet())),
            Timestamp.from(created.minusSeconds(600)),
        )
        val id = UUID.randomUUID()
        jdbc.update(
            """insert into team_decision (id, meeting_id, market, model_id, prompt_version, status, discard_reason, budget_exceeded,
               valid_until, payload, input_refs, raw_excerpt, input_hash, latency_ms, created_at)
               values (?, ?, ?, 'ollama:qwen3:30b', 'team-trader-v1', ?, ?, ?, ?, $json, $json, null, ?, 1200, ?)""",
            id,
            meeting,
            market,
            status,
            if (status == "DISCARDED") "schema" else null,
            budgetExceeded,
            Timestamp.from(validUntil),
            "{}",
            "[]",
            "0".repeat(64),
            Timestamp.from(created),
        )
        for (i in items) {
            jdbc.update(
                """insert into team_decision_item (decision_id, seq, market, symbol, action, target_weight, stop_price, target_price,
                   holding_days, reason_codes, supporters, opposers) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 'R1', 'TRADER', '')""",
                id,
                i.seq,
                i.market ?: market,
                i.symbol,
                i.action,
                BigDecimal(i.weight),
                i.stop?.let(::BigDecimal),
                i.target?.let(::BigDecimal),
                i.holdingDays,
            )
        }
        mine += id.toString()
        return id.toString()
    }

    fun read(asOf: Instant): List<TeamDecisionInput> = ViewTeamDecisionSource(jdbc).decisions(asOf).filter { it.decisionId in mine }

    companion object {
        private val DAYS = AtomicLong()
    }
}

/** PostgreSQL 판과 H2 판의 V46 뷰가 같게 거르는지 두 DB에서 같은 사례로 본다. */
class TeamDecisionViewCases(
    private val rows: TeamDecisionRows,
) {
    private val asOf = Instant.parse("2026-11-19T01:00:00Z")
    private val hour = Duration.ofHours(1)

    private fun item(
        seq: Int,
        symbol: String,
        action: String,
        market: String? = null,
    ) = TeamDecisionRows.Item(seq, symbol, action, market = market)

    fun onlyAcceptedDecisionsAreRead() {
        val accepted =
            rows.decision(
                asOf.minusSeconds(60),
                asOf.plus(hour),
                listOf(TeamDecisionRows.Item(1, "005930", "BUY", "0.25", stop = "9500", target = "12000", holdingDays = 7)),
            )
        rows.decision(asOf.minusSeconds(60), asOf.plus(hour), listOf(item(1, "000660", "BUY")), status = "DISCARDED")
        val read = rows.read(asOf).single()
        assertEquals(accepted, read.decisionId)
        assertEquals(1, read.seq)
        assertEquals(Market.KR, read.market)
        assertEquals(Symbol("005930"), read.symbol)
        assertEquals(TeamAction.BUY, read.action)
        assertEquals(0, BigDecimal("0.25").compareTo(read.targetWeight))
        assertEquals(0, BigDecimal("9500").compareTo(read.stopPrice))
        assertEquals(0, BigDecimal("12000").compareTo(read.targetPrice))
        assertEquals(7, read.holdingDays)
        assertEquals(asOf.minusSeconds(60), read.decidedAt)
        assertEquals(asOf.plus(hour), read.validUntil)
        assertTrue(read.meetingId.isNotBlank())
    }

    fun onlyDecisionsDecidedByAsOfAndStillValidAreRead() {
        fun at(
            created: Instant,
            validUntil: Instant,
            symbol: String,
        ) = rows.decision(created, validUntil, listOf(item(1, symbol, "HOLD")))
        val earlier = at(asOf.minusSeconds(60), asOf.plus(hour), "005930")
        val atAsOf = at(asOf, asOf.plusSeconds(1), "000660")
        at(asOf.plusSeconds(1), asOf.plus(hour), "035420")
        at(asOf.minus(hour), asOf, "051910")
        at(asOf.minus(hour), asOf.minusSeconds(1), "005380")
        assertEquals(setOf(earlier, atAsOf), rows.read(asOf).map { it.decisionId }.toSet())
    }

    fun buysOfABudgetExceededDecisionAreLeftOut() {
        val over =
            rows.decision(
                asOf.minusSeconds(60),
                asOf.plus(hour),
                listOf(item(1, "005930", "BUY"), item(2, "000660", "SELL"), item(3, "035420", "HOLD")),
                budgetExceeded = true,
            )
        val normal = rows.decision(asOf.minusSeconds(60), asOf.plus(hour), listOf(item(1, "005930", "BUY")))
        val read = rows.read(asOf)
        assertEquals(
            setOf(2 to TeamAction.SELL, 3 to TeamAction.HOLD),
            read.filter { it.decisionId == over }.map { it.seq to it.action }.toSet(),
        )
        assertEquals(listOf(TeamAction.BUY), read.filter { it.decisionId == normal }.map { it.action })
    }

    fun itemsOfAnotherMarketAreLeftOut() {
        val id = rows.decision(asOf.minusSeconds(60), asOf.plus(hour), listOf(item(1, "005930", "BUY"), item(2, "AAPL", "BUY", "US")))
        assertEquals(listOf(id to 1), rows.read(asOf).map { it.decisionId to it.seq })
    }

    /** 읽을 수 없는 종목 코드의 줄은 버리고, 표기만 다른 국내 종목 코드는 맞춘다. */
    fun unreadableSymbolsAreDropped() {
        val id = rows.decision(asOf.minusSeconds(60), asOf.plus(hour), listOf(item(1, "BAD\$CODE", "BUY"), item(2, "5930", "SELL")))
        val read = rows.read(asOf)
        assertEquals(listOf(id to 2), read.map { it.decisionId to it.seq })
        assertEquals(Symbol("005930"), read.single().symbol)
    }

    /** H2 판에는 CHECK가 없어서 모르는 행동·시장도 들어간다. 엔진은 그런 줄을 버린다(fail closed). */
    fun unknownActionsAndMarketsAreDropped() {
        val weird = rows.decision(asOf.minusSeconds(60), asOf.plus(hour), listOf(item(1, "005930", "WAIT"), item(2, "000660", "HOLD")))
        rows.decision(asOf.minusSeconds(60), asOf.plus(hour), listOf(item(1, "7203", "BUY")), market = "JP")
        assertEquals(listOf(weird to 2), rows.read(asOf).map { it.decisionId to it.seq })
    }
}
