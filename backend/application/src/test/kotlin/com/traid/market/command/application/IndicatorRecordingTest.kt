package com.traid.market.command.application

import com.traid.market.command.domain.entity.IndicatorObservation
import com.traid.market.command.domain.repository.IndicatorObservationRepository
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.testsupport.MutableClock
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IndicatorRecordingTest {
    private val clock = MutableClock(Instant.parse("2026-11-09T01:00:00Z"))

    private class MemoryRepo : IndicatorObservationRepository {
        val rows = mutableListOf<IndicatorObservation>()

        override fun latest(indicatorId: String) = rows.filter { it.indicatorId == indicatorId }.maxByOrNull { it.observedAt }

        override fun save(observation: IndicatorObservation) {
            rows += observation
        }
    }

    private class Globals(
        var value: String = "1",
        var asOf: Instant? = Instant.parse("2026-11-09T01:00:00Z"),
    ) : GlobalIndicatorProvider {
        override fun supports(id: GlobalIndicatorId) = true

        override fun snapshot(id: GlobalIndicatorId) =
            GlobalIndicatorSnapshot(id, BigDecimal(value), null, BigDecimal("0.01"), asOf, Granularity.INTRADAY, emptyList(), "stub", true)
    }

    private class Indexes : IndexQuoteProvider {
        override fun supports(id: IndexId) = true

        override fun quote(id: IndexId) =
            IndexQuote(id, BigDecimal("100"), null, null, Instant.parse("2026-11-09T00:59:30Z"), null, "stub", true)
    }

    @Test
    fun globalBoardRecordsEachIndicatorWithPrefixAndSkipsUnchangedRefresh() {
        val repo = MemoryRepo()
        val provider = Globals()
        val board = GlobalIndicatorBoardUseCase(listOf(provider), clock, recorder = ThrottledIndicatorRecorder(repo))
        board.board()
        assertEquals(GlobalIndicatorId.entries.size, repo.rows.size)
        assertTrue(repo.rows.all { it.indicatorId.startsWith("global:") })

        clock.now = clock.now.plusSeconds(61) // 캐시 만료, 값과 asOf는 그대로
        board.board()
        assertEquals(GlobalIndicatorId.entries.size, repo.rows.size)

        clock.now = clock.now.plusSeconds(61)
        provider.value = "2"
        provider.asOf = Instant.parse("2026-11-09T01:03:00Z")
        board.board()
        assertEquals(GlobalIndicatorId.entries.size * 2, repo.rows.size)
    }

    @Test
    fun indexBoardRecordsPlainIdsAndThrottlesPerMinute() {
        val repo = MemoryRepo()
        val board = IndexBoardUseCase(listOf(Indexes()), clock, ThrottledIndicatorRecorder(repo))
        board.board()
        assertEquals(IndexId.entries.map { it.name }.toSet(), repo.rows.map { it.indicatorId }.toSet())
        clock.now = clock.now.plusSeconds(61)
        board.board() // 같은 asOf, 같은 값
        assertEquals(IndexId.entries.size, repo.rows.size)
    }

    @Test
    fun globalBoardStillWorksWhenRecorderThrows() {
        val board = GlobalIndicatorBoardUseCase(listOf(Globals()), clock, recorder = { error("db down") })
        val result = board.board()
        assertEquals(GlobalIndicatorId.entries.size, result.size)
        assertNotNull(result.first().value)
    }

    @Test
    fun indexBoardStillWorksWhenRecorderThrows() {
        val board = IndexBoardUseCase(listOf(Indexes()), clock) { error("db down") }
        assertEquals(IndexId.entries.size, board.board().size)
    }

    @Test
    fun throttledRecorderSurvivesRepositoryFailure() {
        val failing =
            object : IndicatorObservationRepository {
                override fun latest(indicatorId: String): IndicatorObservation? = error("boom")

                override fun save(observation: IndicatorObservation) = error("boom")
            }
        ThrottledIndicatorRecorder(failing).record(listOf(IndicatorObservation("X", clock.now, BigDecimal.ONE, null, "s")))
    }
}
