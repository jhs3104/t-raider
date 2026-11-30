package com.traid.market.infra.scheduler

import com.traid.market.command.application.GlobalIndicatorBoardService
import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.application.IndexBoardService
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.application.ThrottledIndicatorRecorder
import com.traid.market.command.domain.entity.IndicatorObservation
import com.traid.market.command.domain.repository.IndicatorObservationRepository
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.market.infra.adapter.TossRefreshGate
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
        MarketBoardRefreshScheduler(indexes, globals) { true }.run()
        assertEquals(IndexId.entries.size + GlobalIndicatorId.entries.size, repo.rows.size)
    }

    @Test
    fun aFailingBoardOnlyLogsAndTheOtherStillRuns() {
        val failingIndex =
            object : IndexQuoteProvider {
                override fun supports(id: IndexId) = true

                override fun quote(id: IndexId): IndexQuote = error("boom")
            }
        MarketBoardRefreshScheduler(IndexBoardService(listOf(failingIndex), clock, recorder), globals) { true }.run()
        assertTrue(repo.rows.any { it.indicatorId.startsWith("global:") })

        val brokenRecorder = ThrottledIndicatorRecorder(MemoryRepo())
        MarketBoardRefreshScheduler(
            IndexBoardService(emptyList(), clock, brokenRecorder),
            GlobalIndicatorBoardService(emptyList(), clock, recorder = recorder),
        ) { true }.run()
    }

    @Test
    fun theTossTokenCannotBePersistedSoTheScheduledRefreshIsSkippedWithOneWarning() {
        var calls = 0
        val spyIndexes =
            IndexBoardService(
                listOf(
                    object : IndexQuoteProvider {
                        override fun supports(id: IndexId) = true

                        override fun quote(id: IndexId): IndexQuote {
                            calls++
                            return IndexQuote(id, BigDecimal("100"), null, null, now, null, "stub", true)
                        }
                    },
                ),
                clock,
                recorder,
            )
        val scheduler = MarketBoardRefreshScheduler(spyIndexes, globals) { false }
        val logger = org.slf4j.LoggerFactory.getLogger(MarketBoardRefreshScheduler::class.java) as ch.qos.logback.classic.Logger
        val appender =
            ch.qos.logback.core.read
                .ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>()
                .also { it.start() }
        logger.addAppender(appender)
        try {
            scheduler.run()
            scheduler.run()
            scheduler.run()
        } finally {
            logger.detachAppender(appender)
        }
        assertEquals(0, calls)
        assertTrue(repo.rows.isEmpty())
        assertEquals(1, appender.list.count { it.level == ch.qos.logback.classic.Level.WARN })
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
            .withBean(TossRefreshGate::class.java, { TossRefreshGate { true } })
            .withUserConfiguration(MarketBoardRefreshScheduler::class.java)

    @Test
    fun noJobWhenSchedulingIsOff() {
        runner.withPropertyValues("traid.scheduling.enabled=false").run { ctx ->
            assertEquals(0, ctx.getBeansOfType(MarketBoardRefreshScheduler::class.java).size)
        }
        runner.run { ctx -> assertEquals(1, ctx.getBeansOfType(MarketBoardRefreshScheduler::class.java).size) }
    }
}
