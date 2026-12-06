package com.traid.trading.infra.persistence

import com.traid.common.Exchange
import com.traid.common.Symbol
import com.traid.support.DbTest
import com.traid.trading.command.application.ClassifiedDisclosure
import com.traid.trading.command.application.DisclosureCountGroup
import com.traid.trading.command.application.DisclosureCountRecord
import com.traid.trading.command.application.DisclosureFetchFailure
import com.traid.trading.command.application.DisclosureGroupCount
import com.traid.trading.command.application.DisclosureNameCount
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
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
    ) = ClassifiedDisclosure(
        no,
        code?.let(::Symbol),
        if (code == null) null else Exchange.KOSPI,
        "삼성전자",
        "주식소각결정",
        LocalDate.of(2025, 3, 4),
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
}
