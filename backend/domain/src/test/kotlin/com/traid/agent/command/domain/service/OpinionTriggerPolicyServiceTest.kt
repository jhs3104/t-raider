package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.EventKind
import com.traid.agent.command.domain.vo.JudgmentDirection
import com.traid.agent.command.domain.vo.Materiality
import com.traid.agent.command.domain.vo.OpinionTriggerConfig
import com.traid.agent.command.domain.vo.SymbolPriority
import com.traid.agent.command.domain.vo.TriggerCandidate
import com.traid.agent.command.domain.vo.TriggerDisclosure
import com.traid.agent.command.domain.vo.TriggerJudgment
import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpinionTriggerPolicyServiceTest {
    private val now = Instant.parse("2026-11-25T01:00:00Z")
    private var n = 0

    private fun uuid() = UUID.fromString("00000000-0000-0000-0000-%012d".format(++n))

    private fun news(
        symbol: String = "005930",
        priority: SymbolPriority? = SymbolPriority.INDEX_MEMBER,
        direction: JudgmentDirection = JudgmentDirection.POSITIVE,
        probability: String = "0.85",
        withheld: Boolean = false,
        late: Boolean = false,
        age: Duration = Duration.ofMinutes(10),
        backfill: Boolean = false,
        attempts: Int = 0,
        judged: Boolean = true,
    ) = TriggerCandidate(
        clusterId = uuid(),
        symbol = Symbol(symbol),
        market = Market.KR,
        kind = EventKind.NEWS,
        firstArticleId = uuid(),
        firstPublishedAt = now.minus(age),
        backfill = backfill,
        priority = priority,
        judgment = if (judged) TriggerJudgment(uuid(), direction, BigDecimal(probability), withheld, late) else null,
        attempts = attempts,
    )

    private fun disclosure(
        symbol: String = "005930",
        materiality: Materiality = Materiality.HIGH,
        withheld: Boolean = false,
        probability: String = "0.8",
        age: Duration = Duration.ofMinutes(5),
    ) = TriggerCandidate(
        clusterId = uuid(),
        symbol = Symbol(symbol),
        market = Market.KR,
        kind = EventKind.DISCLOSURE,
        firstArticleId = uuid(),
        firstPublishedAt = now.minus(age),
        backfill = false,
        priority = SymbolPriority.WATCHLIST,
        disclosure = TriggerDisclosure(uuid(), BigDecimal(probability), withheld, materiality),
    )

    private fun plan(
        vararg c: TriggerCandidate,
        last: Map<Pair<Market, Symbol>, Instant> = emptyMap(),
        config: OpinionTriggerConfig = OpinionTriggerConfig(),
    ) = OpinionTriggerPolicyService.plan(c.toList(), last, now, config)

    @Test
    fun aQualifyingNewsClusterTriggersOneOpinion() {
        val c = news()
        val p = plan(c)
        assertEquals(1, p.jobs.size)
        assertEquals(c, p.jobs.single().trigger)
        assertEquals(1, p.queued)
    }

    @Test
    fun conditionsThatDoNotTrigger() {
        val p =
            plan(
                news(direction = JudgmentDirection.NEUTRAL),
                news(withheld = true),
                news(late = true),
                news(judged = false),
                news(backfill = true),
                news(priority = null),
                disclosure(materiality = Materiality.LOW),
                disclosure(withheld = true),
            )
        assertTrue(p.jobs.isEmpty())
        assertEquals(
            mapOf(
                OpinionTriggerPolicyService.JUDGMENT_NEUTRAL to 1,
                OpinionTriggerPolicyService.JUDGMENT_WITHHELD to 1,
                OpinionTriggerPolicyService.JUDGMENT_LATE to 1,
                OpinionTriggerPolicyService.NO_JUDGMENT to 1,
                OpinionTriggerPolicyService.BACKFILL to 1,
                OpinionTriggerPolicyService.NOT_TRADABLE to 1,
                OpinionTriggerPolicyService.LOW_MATERIALITY to 1,
                OpinionTriggerPolicyService.DISCLOSURE_WITHHELD to 1,
            ),
            p.notEligible,
        )
    }

    @Test
    fun negativeJudgmentsAndMaterialDisclosuresDoTrigger() {
        val p =
            plan(
                news(symbol = "000660", direction = JudgmentDirection.NEGATIVE),
                disclosure(symbol = "035420", materiality = Materiality.MEDIUM),
            )
        assertEquals(2, p.jobs.size)
    }

    @Test
    fun clustersOlderThanTheLateLimitExpireUncalled() {
        val p = plan(news(age = Duration.ofHours(6).plusMinutes(1)))
        assertTrue(p.jobs.isEmpty())
        assertEquals(1, p.skippedLate)
    }

    @Test
    fun theQueueIsOrderedByPriorityThenProbabilityThenRecencyThenId() {
        val idx = news(symbol = "000001", priority = SymbolPriority.INDEX_MEMBER, probability = "0.99")
        val watchLow = news(symbol = "000002", priority = SymbolPriority.WATCHLIST, probability = "0.70")
        val watchHigh = news(symbol = "000003", priority = SymbolPriority.WATCHLIST, probability = "0.90")
        val held = news(symbol = "000004", priority = SymbolPriority.PAPER_HOLDING, probability = "0.61")
        val account = news(symbol = "000005", priority = SymbolPriority.ACCOUNT_HOLDING, probability = "0.95")
        val sameProbOlder = news(symbol = "000006", priority = SymbolPriority.WATCHLIST, probability = "0.70", age = Duration.ofMinutes(50))
        val p = plan(idx, watchLow, watchHigh, held, account, sameProbOlder, config = OpinionTriggerConfig(maxPerCycle = 10))
        assertEquals(listOf("000004", "000005", "000003", "000002", "000006", "000001"), p.jobs.map { it.symbol.value })
    }

    @Test
    fun atMostMaxPerCycleJobsRunAndTheRestWait() {
        val all = (1..7).map { news(symbol = "%06d".format(it)) }.toTypedArray()
        val p = plan(*all)
        assertEquals(5, p.jobs.size)
        assertEquals(2, p.deferred)
    }

    @Test
    fun aFullQueueDropsTheLowestPriorityFirst() {
        val high = news(symbol = "000001", priority = SymbolPriority.PAPER_HOLDING)
        val mid = news(symbol = "000002", priority = SymbolPriority.WATCHLIST)
        val low = news(symbol = "000003", priority = SymbolPriority.INDEX_MEMBER)
        val p = plan(low, mid, high, config = OpinionTriggerConfig(maxQueue = 2))
        assertEquals(1, p.droppedQueueFull)
        assertEquals(listOf("000001", "000002"), p.jobs.map { it.symbol.value })
    }

    @Test
    fun aSymbolInItsCooldownWaitsAndThenItsClustersBecomeOneOpinion() {
        val older = news(age = Duration.ofMinutes(90))
        val newer = disclosure(age = Duration.ofMinutes(20))
        val key = Market.KR to Symbol("005930")
        // 1시간 전에 의견이 있었다: 쉬는 시간(2시간) 안이라 기다린다
        val waiting = plan(older, newer, last = mapOf(key to now.minus(Duration.ofHours(1))))
        assertTrue(waiting.jobs.isEmpty())
        assertEquals(2, waiting.waitingCooldown)
        // 쉬는 시간이 끝났다: 가장 먼저 열린 묶음이 trigger, 나머지는 pending으로 함께 소비된다
        val ready = plan(older, newer, last = mapOf(key to now.minus(Duration.ofHours(2))))
        val job = ready.jobs.single()
        assertEquals(older.clusterId, job.trigger.clusterId)
        assertEquals(listOf(newer.clusterId), job.pending.map { it.clusterId })
    }

    @Test
    fun failedClustersAreRetriedUpToMaxAttemptsThenGivenUp() {
        assertEquals(1, plan(news(attempts = 1)).jobs.size)
        val p = plan(news(attempts = 2))
        assertTrue(p.jobs.isEmpty())
        assertEquals(1, p.givenUp)
    }
}
