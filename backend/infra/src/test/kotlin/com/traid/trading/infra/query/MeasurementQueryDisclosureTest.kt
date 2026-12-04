package com.traid.trading.infra.query

import com.traid.trading.command.application.DisclosureCountGroup
import com.traid.trading.command.application.DisclosureCountRecord
import com.traid.trading.command.application.DisclosureCountStore
import com.traid.trading.command.application.DisclosureFetchFailure
import com.traid.trading.command.application.DisclosureGroupCount
import com.traid.trading.command.application.DisclosureNameCount
import com.traid.trading.command.application.RollingBacktestRecord
import com.traid.trading.command.application.RollingBacktestStore
import com.traid.trading.command.application.SignalScoreRecord
import com.traid.trading.command.application.SignalScoreStore
import com.traid.trading.command.domain.vo.DisclosureSignalKind
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeasurementQueryDisclosureTest {
    private val none =
        object : SignalScoreStore, RollingBacktestStore {
            override fun save(record: SignalScoreRecord) {}

            override fun save(record: RollingBacktestRecord) {}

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
        val view = MeasurementQueryService(none, none, One(record)).latestDisclosureCount()!!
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
        val view = MeasurementQueryService(none, none, One(failed)).latestDisclosureCount()!!
        assertEquals(false, view.complete)
        assertEquals(3, view.failures.single().page)
    }

    @Test
    fun nothingStoredIsNull() {
        assertNull(MeasurementQueryService(none, none, One(null)).latestDisclosureCount())
    }
}
