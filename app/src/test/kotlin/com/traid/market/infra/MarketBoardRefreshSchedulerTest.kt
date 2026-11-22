package com.traid.market.infra

import com.traid.market.command.application.GlobalIndicatorBoardService
import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.application.IndexBoardService
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.application.ThrottledIndicatorRecorder
import com.traid.market.command.domain.GlobalIndicatorId
import com.traid.market.command.domain.GlobalIndicatorSnapshot
import com.traid.market.command.domain.Granularity
import com.traid.market.command.domain.IndexId
import com.traid.market.command.domain.IndexQuote
import com.traid.market.command.domain.IndicatorObservation
import com.traid.market.command.domain.IndicatorObservationRepository
import com.traid.testsupport.MutableClock
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.scheduling.annotation.Scheduled
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarketBoardRefreshSchedulerTest {
    private class MemoryRepo : IndicatorObservationRepository {
        val rows = mutableListOf<IndicatorObservation>()

        override fun latest(indicatorId: String) = rows.filter { it.indicatorId == indicatorId }.maxByOrNull { it.observedAt }

        override fun save(observation: IndicatorObservation) {
            rows += observation
        }
    }

    private val now = Instant.parse("2026-11-22T14:53:00Z")
    private val repo = MemoryRepo()
    private val recorder = ThrottledIndicatorRecorder(repo)
    private val clock = MutableClock(now)

    private val indexes =
        IndexBoardService(
            listOf(
                object : IndexQuoteProvider {
                    override fun supports(id: IndexId) = true

                    override fun quote(id: IndexId) = IndexQuote(id, BigDecimal("100"), null, null, now, null, "stub", true)
                },
            ),
            clock,
            recorder,
        )
    private val globals =
        GlobalIndicatorBoardService(
            listOf(
                object : GlobalIndicatorProvider {
                    override fun supports(id: GlobalIndicatorId) = true

                    override fun snapshot(id: GlobalIndicatorId) =
                        GlobalIndicatorSnapshot(id, BigDecimal("1"), null, null, now, Granularity.INTRADAY, emptyList(), "stub", true)
                },
            ),
            clock,
            recorder = recorder,
        )

    @Test
    fun writesHistoryForBothBoardsWithoutAnyApiCall() {
        MarketBoardRefreshScheduler(indexes, globals).run()
        assertEquals(IndexId.entries.size + GlobalIndicatorId.entries.size, repo.rows.size)
    }

    @Test
    fun aFailingBoardOnlyLogsAndTheOtherStillRuns() {
        val failingIndex =
            object : IndexQuoteProvider {
                override fun supports(id: IndexId) = true

                override fun quote(id: IndexId): IndexQuote = error("boom")
            }
        MarketBoardRefreshScheduler(IndexBoardService(listOf(failingIndex), clock, recorder), globals).run()
        assertTrue(repo.rows.any { it.indicatorId.startsWith("global:") })

        val brokenRecorder = ThrottledIndicatorRecorder(MemoryRepo())
        MarketBoardRefreshScheduler(
            IndexBoardService(emptyList(), clock, brokenRecorder),
            GlobalIndicatorBoardService(emptyList(), clock, recorder = recorder),
        ).run()
    }

    @Test
    fun runsEveryMinuteAfterAShortDelayOnItsOwnThreadPool() {
        val a = MarketBoardRefreshScheduler::class.java.getMethod("run").getAnnotation(Scheduled::class.java)
        assertEquals("PT1M", a.fixedDelayString)
        assertEquals("PT15S", a.initialDelayString)
        assertEquals("marketRefreshScheduler", a.scheduler)
    }

    private val runner =
        ApplicationContextRunner()
            .withBean(IndexBoardService::class.java, { indexes })
            .withBean(GlobalIndicatorBoardService::class.java, { globals })
            .withUserConfiguration(MarketBoardRefreshScheduler::class.java)

    @Test
    fun noJobWhenSchedulingIsOff() {
        runner.withPropertyValues("traid.scheduling.enabled=false").run { ctx ->
            assertEquals(0, ctx.getBeansOfType(MarketBoardRefreshScheduler::class.java).size)
        }
        runner.run { ctx -> assertEquals(1, ctx.getBeansOfType(MarketBoardRefreshScheduler::class.java).size) }
    }
}
