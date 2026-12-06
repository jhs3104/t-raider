package com.traid.trading.infra.persistence

import com.traid.common.Exchange
import com.traid.common.Symbol
import com.traid.support.DbTest
import com.traid.trading.command.application.ClassifiedDisclosure
import com.traid.trading.command.application.DisclosureCountGroup
import com.traid.trading.command.application.DisclosureCountRecord
import com.traid.trading.command.application.DisclosureFetchFailure
import com.traid.trading.command.application.DisclosureGroupCount
import com.traid.trading.command.application.DisclosureKindScore
import com.traid.trading.command.application.DisclosureNameCount
import com.traid.trading.command.application.DisclosureScoreRecord
import com.traid.trading.command.domain.vo.DisclosureExit
import com.traid.trading.command.domain.vo.DisclosureOutcome
import com.traid.trading.command.domain.vo.DisclosureScoreCriteria
import com.traid.trading.command.domain.vo.DisclosureScoreSummary
import com.traid.trading.command.domain.vo.DisclosureSignal
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import com.traid.trading.command.domain.vo.PricePoint
import com.traid.trading.command.domain.vo.ScoredDisclosure
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DisclosureStoresTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    private val t0 = Instant.parse("2026-12-04T01:00:00Z")

    @BeforeEach
    fun clean() {
        jdbc.update("delete from trading_disclosure_signal")
        jdbc.update("delete from trading_backtest_result")
    }

    private fun disclosure(
        no: String,
        kind: DisclosureSignalKind = DisclosureSignalKind.SHAREHOLDER_RETURN,
        code: String? = "005930",
        at: Instant = t0,
        version: String = "disclosure-kinds-v1",
        on: LocalDate = LocalDate.of(2025, 3, 4),
    ) = ClassifiedDisclosure(
        no,
        code?.let(::Symbol),
        if (code == null) null else Exchange.KOSPI,
        "삼성전자",
        "주식소각결정",
        on,
        kind,
        version,
        at,
    )

    @Test
    fun classifiedDisclosuresAreUpsertedByReceiptNumber() {
        val store = JdbcClassifiedDisclosureStore(jdbc)
        store.upsert(listOf(disclosure("20250304000001"), disclosure("20250304000002", code = null)))
        store.upsert(
            listOf(disclosure("20250304000001", DisclosureSignalKind.DILUTION, at = t0.plusSeconds(60), version = "disclosure-kinds-v2")),
        )
        assertEquals(2, jdbc.queryForObject("select count(*) from trading_disclosure_signal", Int::class.java))
        val row = jdbc.queryForMap("select * from trading_disclosure_signal where rcept_no = '20250304000001'")
        assertEquals("DILUTION", row["kind"])
        assertEquals("005930", row["stock_code"])
        assertEquals("KOSPI", row["exchange"])
        assertEquals("disclosure-kinds-v2", row["kind_rule_version"])
        assertEquals("삼성전자", row["corp_name"])
        assertEquals("주식소각결정", row["report_nm"])
        assertEquals(java.sql.Date.valueOf(LocalDate.of(2025, 3, 4)), row["rcept_dt"])
        assertEquals(t0.plusSeconds(60), (row["fetched_at"] as java.sql.Timestamp).toInstant())
        val unlisted = jdbc.queryForMap("select * from trading_disclosure_signal where rcept_no = '20250304000002'")
        assertNull(unlisted["stock_code"])
        assertNull(unlisted["exchange"])
        assertEquals("disclosure-kinds-v1", unlisted["kind_rule_version"])
    }

    @Test
    fun onlyKnownKindsAreAccepted() {
        assertFailsWith<Exception> {
            jdbc.update(
                """insert into trading_disclosure_signal (rcept_no, stock_code, exchange, corp_name, report_nm, rcept_dt, kind,
                       kind_rule_version, fetched_at)
                   values ('x', null, 'KOSPI', 'c', 'n', '2025-01-01', 'EARNINGS', 'v1', now())""",
            )
        }
    }

    private fun record(at: Instant) =
        DisclosureCountRecord(
            ranAt = at,
            ruleSetVersion = "v1",
            from = LocalDate.of(2023, 12, 4),
            to = LocalDate.of(2026, 12, 4),
            calls = 9_000,
            windowsPlanned = 13,
            windowsFetched = 12,
            rows = 880_000,
            stored = 4_000,
            failures = listOf(DisclosureFetchFailure(LocalDate.of(2026, 9, 4), LocalDate.of(2026, 12, 3), 42, "status=020 message=x")),
            groups =
                listOf(
                    DisclosureGroupCount(
                        DisclosureCountGroup.INDEX_MEMBERS_KR,
                        200,
                        mapOf(
                            DisclosureSignalKind.SHAREHOLDER_RETURN to 310,
                            DisclosureSignalKind.SUPPLY_CONTRACT to 120,
                            DisclosureSignalKind.DILUTION to 15,
                        ),
                        mapOf(
                            DisclosureSignalKind.SHAREHOLDER_RETURN to mapOf(2024 to 100, 2025 to 210),
                            DisclosureSignalKind.SUPPLY_CONTRACT to mapOf(2025 to 120),
                            DisclosureSignalKind.DILUTION to emptyMap(),
                        ),
                    ),
                    DisclosureGroupCount(
                        DisclosureCountGroup.KOSDAQ,
                        null,
                        DisclosureSignalKind.entries.associateWith { 0 },
                        DisclosureSignalKind.entries.associateWith { emptyMap() },
                    ),
                ),
            names =
                listOf(
                    DisclosureNameCount("주식소각결정", 400, 12, DisclosureSignalKind.SHAREHOLDER_RETURN),
                    DisclosureNameCount("자기주식취득결과보고서", 300, 0, null),
                ),
            namesTruncated = true,
            nameKeywords = listOf("자기주식", "소각"),
        )

    @Test
    fun countResultsRoundTripAndTheLatestWins() {
        val store = JdbcDisclosureCountStore(jdbc)
        assertNull(store.latest())
        store.save(record(t0))
        val newer = record(t0.plusSeconds(60))
        store.save(newer)
        assertEquals(newer, store.latest())
        assertEquals(
            "DISCLOSURE_COUNT",
            jdbc.queryForObject("select distinct kind from trading_backtest_result", String::class.java),
        )
    }

    @Test
    fun countResultsDoNotShowUpAsOtherMeasurements() {
        JdbcDisclosureCountStore(jdbc).save(record(t0))
        assertNull(JdbcSignalScoreStore(jdbc).latest())
        assertNull(JdbcRollingBacktestStore(jdbc).latest())
    }

    @Test
    fun scoringReadsOnlyTheAskedKindRuleVersionWithinTheRange() {
        val store = JdbcClassifiedDisclosureStore(jdbc)
        store.upsert(
            listOf(
                disclosure("1", version = "disclosure-kinds-v2", on = LocalDate.of(2025, 3, 5)),
                disclosure("2", version = "disclosure-kinds-v2", code = null, on = LocalDate.of(2025, 3, 4)),
                disclosure("3", version = "disclosure-kinds-v1", on = LocalDate.of(2025, 3, 4)),
                disclosure("4", version = "disclosure-kinds-v2", on = LocalDate.of(2025, 3, 6)),
                disclosure("5", DisclosureSignalKind.DILUTION, version = "disclosure-kinds-v2", on = LocalDate.of(2025, 3, 3)),
            ),
        )
        val read = store.read("disclosure-kinds-v2", LocalDate.of(2025, 3, 3), LocalDate.of(2025, 3, 5))
        assertEquals(listOf("5", "2", "1"), read.map { it.rceptNo })
        assertEquals(disclosure("1", version = "disclosure-kinds-v2", on = LocalDate.of(2025, 3, 5)), read.last())
        assertNull(read[1].symbol)
        assertNull(read[1].exchange)
        assertEquals(DisclosureSignalKind.DILUTION, read[0].kind)
    }

    private fun scoreRecord(at: Instant): DisclosureScoreRecord {
        val kind = DisclosureSignalKind.SUPPLY_CONTRACT
        val scored =
            ScoredDisclosure(
                DisclosureSignal("20250304000001", kind, Symbol("005930"), LocalDate.of(2025, 3, 4)),
                DisclosureOutcome.Closed(
                    entryDate = LocalDate.of(2025, 3, 5),
                    entryPrice = BigDecimal("70000"),
                    stopPrice = BigDecimal("66500"),
                    exitDate = LocalDate.of(2025, 3, 7),
                    exitPoint = PricePoint.OPEN,
                    exitPrice = BigDecimal("66000"),
                    exit = DisclosureExit.STOP_LOSS,
                    heldTradingDays = 3,
                    grossReturnPct = BigDecimal("-5.714285714285714"),
                    netReturnPct = BigDecimal("-6.014285714285714"),
                ),
                BigDecimal("0.5"),
            )
        return DisclosureScoreRecord(
            ranAt = at,
            ruleSetVersion = "v1",
            kindRuleVersion = "disclosure-kinds-v2",
            from = LocalDate.of(2023, 12, 4),
            to = LocalDate.of(2026, 12, 4),
            targets = 201,
            targetsWithBars = 199,
            disclosures = 1700,
            outsideTargets = 20,
            kinds =
                DisclosureSignalKind.entries.map { k ->
                    DisclosureKindScore(
                        kind = k,
                        criteria = DisclosureScoreCriteria.of(k),
                        summary =
                            if (k == kind) {
                                DisclosureScoreSummary.of(
                                    listOf(LocalDate.of(2025, 3, 5) to scored.excessOverMembersPct),
                                    LocalDate.of(2023, 12, 4),
                                    LocalDate.of(2026, 12, 4),
                                )
                            } else {
                                DisclosureScoreSummary.of(emptyList(), LocalDate.of(2023, 12, 4), LocalDate.of(2026, 12, 4))
                            },
                        detected = if (k == kind) 4 else 0,
                        overlapping = if (k == kind) 1 else 0,
                        unfinished = 0,
                        withoutBars = if (k == kind) 1 else 0,
                        entryMissing = if (k == kind) 1 else 0,
                        unscored = 0,
                        scored = if (k == kind) 1 else 0,
                        exits = if (k == kind) mapOf("STOP_LOSS" to 1) else emptyMap(),
                        signals = if (k == kind) listOf(scored) else emptyList(),
                        signalsTruncated = false,
                    )
                },
        )
    }

    @Test
    fun scoreResultsRoundTripWithTheirCriteriaAndTheLatestWins() {
        val store = JdbcDisclosureScoreStore(jdbc)
        assertNull(store.latest())
        store.save(scoreRecord(t0))
        val newer = scoreRecord(t0.plusSeconds(60))
        store.save(newer)
        assertEquals(newer, store.latest())
        assertEquals(
            DisclosureScoreCriteria.of(DisclosureSignalKind.DILUTION),
            store
                .latest()!!
                .kinds
                .last()
                .criteria,
        )
        assertEquals(
            "DISCLOSURE_SCORE",
            jdbc.queryForObject("select distinct kind from trading_backtest_result", String::class.java),
        )
    }

    @Test
    fun scoreResultsDoNotShowUpAsOtherMeasurements() {
        JdbcDisclosureScoreStore(jdbc).save(scoreRecord(t0))
        assertNull(JdbcDisclosureCountStore(jdbc).latest())
        assertNull(JdbcSignalScoreStore(jdbc).latest())
        JdbcDisclosureCountStore(jdbc).save(record(t0))
        assertEquals(scoreRecord(t0), JdbcDisclosureScoreStore(jdbc).latest())
    }
}
