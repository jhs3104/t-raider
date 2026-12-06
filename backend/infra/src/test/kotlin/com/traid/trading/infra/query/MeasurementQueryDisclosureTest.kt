package com.traid.trading.infra.query

import com.traid.trading.command.application.DisclosureCountGroup
import com.traid.trading.command.application.DisclosureCountRecord
import com.traid.trading.command.application.DisclosureCountStore
import com.traid.trading.command.application.DisclosureFetchFailure
import com.traid.trading.command.application.DisclosureGroupCount
import com.traid.trading.command.application.DisclosureKindScore
import com.traid.trading.command.application.DisclosureNameCount
import com.traid.trading.command.application.DisclosureScoreRecord
import com.traid.trading.command.application.DisclosureScoreStore
import com.traid.trading.command.application.RollingBacktestRecord
import com.traid.trading.command.application.RollingBacktestStore
import com.traid.trading.command.application.SignalScoreRecord
import com.traid.trading.command.application.SignalScoreStore
import com.traid.trading.command.domain.vo.DisclosureScoreCriteria
import com.traid.trading.command.domain.vo.DisclosureScoreSummary
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeasurementQueryDisclosureTest {
    private val none =
        object : SignalScoreStore, RollingBacktestStore, DisclosureScoreStore {
            override fun save(record: SignalScoreRecord) {}

            override fun save(record: RollingBacktestRecord) {}

            override fun save(record: DisclosureScoreRecord) {}

            override fun latest(): Nothing? = null
        }

    private class One(
        val record: DisclosureCountRecord?,
    ) : DisclosureCountStore {
        override fun save(record: DisclosureCountRecord) {}

        override fun latest(): DisclosureCountRecord? = record
    }

    private val record =
        DisclosureCountRecord(
            ranAt = Instant.parse("2026-12-04T01:00:00Z"),
            ruleSetVersion = "v1",
            from = LocalDate.of(2023, 12, 4),
            to = LocalDate.of(2026, 12, 4),
            calls = 10,
            windowsPlanned = 13,
            windowsFetched = 13,
            rows = 900,
            stored = 3,
            failures = emptyList(),
            groups =
                listOf(
                    DisclosureGroupCount(
                        DisclosureCountGroup.KOSPI,
                        null,
                        mapOf(DisclosureSignalKind.DILUTION to 3),
                        mapOf(DisclosureSignalKind.DILUTION to mapOf(2025 to 3)),
                    ),
                ),
            names = listOf(DisclosureNameCount("유상증자결정", 3, 1, DisclosureSignalKind.DILUTION)),
            namesTruncated = false,
            nameKeywords = listOf("자기주식", "소각"),
        )

    @Test
    fun mapsTheLatestCountToTheView() {
        val view = MeasurementQueryService(none, none, One(record), none).latestDisclosureCount()!!
        assertTrue(view.complete)
        assertEquals(mapOf("DILUTION" to 3), view.groups.single().counts)
        assertEquals(mapOf("DILUTION" to mapOf(2025 to 3)), view.groups.single().byYear)
        assertEquals("KOSPI", view.groups.single().group)
        assertEquals("DILUTION", view.names.single().kind)
        assertEquals(listOf("자기주식", "소각"), view.nameKeywords)
        assertTrue(view.note.startsWith("COUNTS ONLY"))
    }

    @Test
    fun aFailureMakesItIncomplete() {
        val failed =
            record.copy(
                failures = listOf(DisclosureFetchFailure(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 3, 31), 3, "status=020")),
            )
        val view = MeasurementQueryService(none, none, One(failed), none).latestDisclosureCount()!!
        assertEquals(false, view.complete)
        assertEquals(3, view.failures.single().page)
    }

    @Test
    fun nothingStoredIsNull() {
        assertNull(MeasurementQueryService(none, none, One(null), none).latestDisclosureCount())
    }

    private class Scores(
        val record: DisclosureScoreRecord?,
    ) : DisclosureScoreStore {
        override fun save(record: DisclosureScoreRecord) {}

        override fun latest(): DisclosureScoreRecord? = record
    }

    private fun summary(vararg pct: String) =
        DisclosureScoreSummary.of(
            pct.mapIndexed { i, p -> LocalDate.of(2025, 1, 1).plusDays(i.toLong()) to BigDecimal(p) },
            LocalDate.of(2025, 1, 1),
            LocalDate.of(2025, 1, 1).plusDays(pct.size - 1L),
        )

    @Test
    fun mapsTheLatestDisclosureScoreWithItsCriteriaAndChecks() {
        val score =
            DisclosureScoreRecord(
                ranAt = Instant.parse("2026-12-06T01:00:00Z"),
                ruleSetVersion = "v1",
                kindRuleVersion = "disclosure-kinds-v2",
                from = LocalDate.of(2023, 12, 4),
                to = LocalDate.of(2026, 12, 4),
                targets = 201,
                targetsWithBars = 199,
                disclosures = 10,
                outsideTargets = 2,
                kinds =
                    listOf(DisclosureSignalKind.SUPPLY_CONTRACT, DisclosureSignalKind.DILUTION).map { k ->
                        DisclosureKindScore(
                            kind = k,
                            criteria = DisclosureScoreCriteria.of(k),
                            summary = summary("-1", "-2", "-1.5", "-1.2"),
                            detected = 4,
                            overlapping = 0,
                            unfinished = 0,
                            withoutBars = 0,
                            entryMissing = 0,
                            unscored = 0,
                            scored = 4,
                            exits = mapOf("MAX_HOLDING" to 4),
                            signals = emptyList(),
                            signalsTruncated = false,
                        )
                    },
            )
        val view = MeasurementQueryService(none, none, One(null), Scores(score)).latestDisclosureScore()!!
        val supply = view.kinds[0]
        assertEquals("ENTRY", supply.use)
        assertEquals("97.5", supply.confidencePct)
        assertEquals(300, supply.minSignals)
        assertEquals(mapOf("signals" to false, "mean" to false, "ci" to false, "halves" to false), supply.checks)
        assertEquals(false, supply.passed)
        val dilution = view.kinds[1]
        assertEquals("GATE", dilution.use)
        assertEquals("95", dilution.confidencePct)
        assertEquals(mapOf("signals" to false, "mean" to true, "ci" to true), dilution.checks)
        assertEquals("disclosure-kinds-v2", view.kindRuleVersion)
        assertTrue(view.note.startsWith("DISCLOSURE"))
        assertNull(MeasurementQueryService(none, none, One(null), Scores(null)).latestDisclosureScore())
    }
}
