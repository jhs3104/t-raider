package com.traid.agent.command.application

import com.traid.account.query.AccountQuery
import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.entity.AgentRejection
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.service.CanonicalJson
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.agent.command.domain.vo.AgentMessageInput
import com.traid.agent.command.domain.vo.DeliberationStep
import com.traid.agent.command.domain.vo.FollowUpFacts
import com.traid.agent.command.domain.vo.FollowUpRequest
import com.traid.agent.command.domain.vo.FollowUpStatus
import com.traid.agent.command.domain.vo.HoldingFacts
import com.traid.agent.command.domain.vo.InputKind
import com.traid.agent.command.domain.vo.JudgmentCounts
import com.traid.agent.command.domain.vo.LongerChartFacts
import com.traid.agent.command.domain.vo.OpinionAction
import com.traid.agent.command.domain.vo.OpinionInputSnapshot
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.TradeOpinion
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.trading.query.PositionView
import com.traid.trading.query.TradingQuery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 협의 1단계(그림자, ADR-0022)의 흐름. LLM은 정해진 답을 차례로 돌려주는 가짜다(실제 Ollama를 부르지 않는다). */
class DeliberationServiceTest {
    private val now = Instant.parse("2026-11-25T01:30:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val symbol = Symbol("005930")
    private val trigger = UUID.randomUUID()
    private val pending = UUID.randomUUID()

    /** 정해진 답을 차례로 돌려준다. 받은 요청을 남긴다. */
    private class ScriptedLlm(
        replies: List<Map<String, Any?>?>,
    ) : AgentLlm {
        val requests = mutableListOf<LlmRequest>()
        private val queue = ArrayDeque(replies)
        override val modelId = "ollama:test"
        override val enabled = true

        override fun chat(request: LlmRequest): LlmReply {
            requests += request
            val next = queue.removeFirstOrNull() ?: return LlmReply.Failed(RejectionReason.UNREACHABLE, 0)
            return LlmReply.Answered(CanonicalJson.write(next), next, 1000)
        }
    }

    private class MemoryMessages(
        val waiting: List<AgentMessage>,
    ) : AgentMessageRepository {
        val saved = mutableListOf<AgentMessage>()

        override fun insert(message: AgentMessage): Boolean = saved.add(message)

        override fun assessedArticles(
            articleIds: Collection<UUID>,
            modelId: String,
            promptVersion: String,
        ) = emptySet<UUID>()

        override fun disclosuresFor(articleIds: Collection<UUID>) = emptyList<AgentMessage>()

        override fun mood(
            market: Market,
            sessionDate: LocalDate,
            promptVersion: String,
        ): AgentMessage? = null

        override fun latestMood(
            market: Market,
            asOf: Instant,
        ): AgentMessage? = null

        override fun consumedTriggerClusters(clusterIds: Collection<UUID>) = emptySet<UUID>()

        override fun latestOpinionAt(targets: Collection<Pair<Market, Symbol>>) = emptyMap<Pair<Market, Symbol>, Instant>()

        override fun awaitingDeliberation(
            since: Instant,
            oneShotPromptVersion: String,
            deliberationPromptVersion: String,
        ): List<AgentMessage> {
            assertEquals("opinion-v2", oneShotPromptVersion)
            assertEquals("opinion-v3", deliberationPromptVersion)
            return waiting
        }
    }

    private class MemoryRejections(
        val attempts: Map<String, Int> = emptyMap(),
    ) : AgentRejectionRepository {
        val recorded = mutableListOf<AgentRejection>()

        override fun record(rejection: AgentRejection) {
            recorded += rejection
        }

        override fun attempts(
            agent: AgentKind,
            triggerRefs: Collection<String>,
        ) = emptyMap<String, Int>()

        override fun attemptsFor(
            promptVersions: Collection<String>,
            triggerRefs: Collection<String>,
        ): Map<String, Int> {
            assertEquals(setOf("opinion-v3", "review-v1"), promptVersions.toSet())
            return attempts.filterKeys { it in triggerRefs }
        }

        override fun purgeOlderThan(before: Instant) = 0
    }

    private val snapshot =
        OpinionInputSnapshot(
            symbol = symbol,
            market = Market.KR,
            name = "삼성전자",
            asOf = now,
            holding = HoldingFacts(false),
            events = emptyList(),
            recentJudgments5d = JudgmentCounts(1, 0, 0, 0),
            chart = null,
            mood = null,
        )

    /** 쉬는 시간에 두 묶음을 소비한 한 번짜리 의견(opinion-v2). */
    private fun oneShot(): AgentMessage =
        TradeOpinion.message(
            UUID.randomUUID(),
            TradeOpinion(OpinionAction.BUY, BigDecimal("0.83"), listOf("news"), listOf("근거")),
            "ollama:test",
            snapshot,
            trigger,
            listOf(pending),
            now.minus(Duration.ofMinutes(40)),
            BigDecimal("0.6"),
            Duration.ofHours(6),
            1000,
            now.minus(Duration.ofMinutes(5)),
        )

    private val basis = mapOf("news" to true, "disclosure" to false, "chart" to true, "mood" to false, "holding" to false)

    private fun opinion(p: String) =
        mapOf(
            "action" to "buy",
            "probability" to BigDecimal(p),
            "basis" to basis,
            "reasons" to listOf("CANARY-OPINION"),
        )

    private fun review(
        challenges: List<String>,
        requests: List<String>,
        adj: String,
    ) = mapOf(
        "challenges" to challenges,
        "requests" to requests,
        "probabilityAdjustment" to BigDecimal(adj),
        "reasons" to listOf("CANARY-REVIEW"),
    )

    private class Fixture(
        val service: DeliberationService,
        val llm: ScriptedLlm,
        val messages: MemoryMessages,
        val rejections: MemoryRejections,
        val followUps: DeliberationFollowUps,
    )

    private fun fixture(
        replies: List<Map<String, Any?>?>,
        waiting: List<AgentMessage> = listOf(oneShot()),
        attempts: Map<String, Int> = emptyMap(),
        settings: AgentSettings = AgentSettings(),
        held: Boolean = false,
    ): Fixture {
        val llm = ScriptedLlm(replies)
        val messages = MemoryMessages(waiting)
        val rejections = MemoryRejections(attempts)
        val builder = mockk<OpinionSnapshotBuilder>()
        every { builder.facts(any(), any()) } returns OpinionSnapshotBuilder.Facts(now, "jev", emptyList(), emptyList(), emptySet())
        every { builder.build(symbol, Market.KR, trigger, setOf(trigger, pending), any()) } returns snapshot
        val followUps = mockk<DeliberationFollowUps>()
        every { followUps.run(any(), symbol, Market.KR, any(), any(), trigger.toString()) } answers {
            @Suppress("UNCHECKED_CAST")
            val requests = firstArg<List<FollowUpRequest>>()
            if (requests.isEmpty()) return@answers null
            FollowUpFacts(
                requests.first(),
                FollowUpStatus.DONE,
                requests.drop(1),
                chart60 = LongerChartFacts(LocalDate.parse("2026-11-24"), 60, 12.0, 4.0, -3.0, 18.0),
            )
        }
        val clusters = mockk<EventClusterQuery>()
        every { clusters.clusters(listOf(trigger)) } returns
            listOf(
                EventClusterView(
                    trigger,
                    Market.KR,
                    symbol,
                    ClusterKindView.NEWS,
                    UUID.randomUUID(),
                    now.minus(Duration.ofMinutes(40)),
                    false,
                    "cluster-v1",
                    now.minus(Duration.ofMinutes(40)),
                    2,
                ),
            )
        val account = mockk<AccountQuery>()
        every { account.holdings() } returns emptyList()
        val trading = mockk<TradingQuery>()
        every { trading.positions() } returns
            if (held) {
                listOf(
                    mockk<PositionView>(relaxed = true).also {
                        every { it.symbol } returns "005930"
                        every { it.market } returns Market.KR
                    },
                )
            } else {
                emptyList()
            }
        val service = DeliberationService(llm, builder, followUps, clusters, account, trading, messages, rejections, settings, clock)
        return Fixture(service, llm, messages, rejections, followUps)
    }

    @Test
    fun aFullDeliberationSavesDraftReviewAndFinalAsOneChain() {
        val f =
            fixture(
                listOf(
                    opinion("0.81"),
                    review(listOf("MOOD_AGAINST", "CHART_EXTENDED"), listOf("LONGER_CHART", "SECTOR_MOVE"), "-0.10"),
                    opinion("0.74"),
                ),
            )
        val report = f.service.scan()
        assertEquals(DeliberationReport(1, 1, 1, 0), report)
        val (draft, rev, final) = f.messages.saved
        assertEquals(listOf(DeliberationStep.DRAFT, DeliberationStep.REVIEW, DeliberationStep.FINAL), f.messages.saved.map { it.step })
        assertEquals(
            setOf(draft.deliberationId),
            f.messages.saved
                .map { it.deliberationId }
                .toSet(),
        )
        assertEquals(AgentKind.OPINION_REVIEW, rev.agent)
        assertTrue(rev.inputs.contains(AgentMessageInput.of(InputKind.REPLY_TO, draft.id)))
        assertTrue(final.inputs.contains(AgentMessageInput.of(InputKind.REPLY_TO, rev.id)))
        assertFalse(final.copiedFromDraft)
        assertEquals(0, BigDecimal("0.74").compareTo(final.probability))
        // 협의는 묶음을 소비하지 않는다(한 번짜리 의견의 대기열과 쉬는 시간은 그대로다).
        assertTrue(f.messages.saved.all { m -> m.inputs.none { it.kind == InputKind.TRIGGER_CLUSTER } })
        // 되묻기는 하나만, 나머지는 건너뛴 것으로 최종 입력에 남는다.
        @Suppress("UNCHECKED_CAST")
        val followUp = final.inputSnapshot["followUp"] as Map<String, Any?>
        assertEquals("LONGER_CHART", followUp["request"])
        assertEquals(listOf("SECTOR_MOVE"), followUp["skipped"])
        // LLM 3번: 초안, 검토, 최종. 모두 그 의견의 등급(보유 아님 → P3)이고, 앞 단계의 근거는 프롬프트에 들어가지 않는다.
        assertEquals(3, f.llm.requests.size)
        assertTrue(f.llm.requests.all { it.work == AgentWork.OPINION_OTHER })
        assertTrue(f.llm.requests.none { CanonicalJson.write(it.user).contains("CANARY") })
        assertTrue(f.rejections.recorded.isEmpty())
    }

    @Test
    fun noChallengeAndNoRequestCopiesTheDraftWithoutAThirdCall() {
        val f = fixture(listOf(opinion("0.81"), review(listOf("NONE"), emptyList(), "0")))
        f.service.scan()
        assertEquals(2, f.llm.requests.size)
        val final = f.messages.saved.last()
        assertEquals(DeliberationStep.FINAL, final.step)
        assertTrue(final.copiedFromDraft)
        assertNull(final.latencyMs)
        assertEquals(0, BigDecimal("0.81").compareTo(final.probability))
        verify(exactly = 0) { f.followUps.run(any(), symbol, Market.KR, any(), any(), any()) }
    }

    @Test
    fun aFinalThatRisesMoreThanATenthIsRejectedAndTheDeliberationCloses() {
        val f = fixture(listOf(opinion("0.70"), review(listOf("THIN_EVIDENCE"), emptyList(), "-0.05"), opinion("0.81")))
        val report = f.service.scan()
        assertEquals(1, report.closed)
        assertEquals(listOf(DeliberationStep.DRAFT, DeliberationStep.REVIEW), f.messages.saved.map { it.step })
        assertEquals(
            RejectionReason.OUT_OF_RANGE,
            f.rejections.recorded
                .single()
                .reason,
        )
        assertEquals(
            "opinion-v3",
            f.rejections.recorded
                .single()
                .promptVersion,
        )
        assertEquals(
            trigger.toString(),
            f.rejections.recorded
                .single()
                .triggerRef,
        )
    }

    @Test
    fun aFailedReviewClosesTheDeliberationWithoutAFinal() {
        val f = fixture(listOf(opinion("0.81"), mapOf("challenges" to listOf("BUY_NOW"))))
        f.service.scan()
        assertEquals(listOf(DeliberationStep.DRAFT), f.messages.saved.map { it.step })
        assertEquals(
            "review-v1",
            f.rejections.recorded
                .single()
                .promptVersion,
        )
    }

    @Test
    fun noneMixedWithAChallengeIsRejected() {
        val f = fixture(listOf(opinion("0.81"), review(listOf("NONE", "MOOD_AGAINST"), emptyList(), "0")))
        f.service.scan()
        assertEquals(listOf(DeliberationStep.DRAFT), f.messages.saved.map { it.step })
        assertEquals(
            RejectionReason.SCHEMA_INVALID,
            f.rejections.recorded
                .single()
                .reason,
        )
    }

    @Test
    fun attemptsAndTheCycleCapAreRespected() {
        val spent = fixture(listOf(opinion("0.81")), attempts = mapOf(trigger.toString() to 2))
        assertEquals(0, spent.service.scan().started)
        assertTrue(spent.llm.requests.isEmpty())

        val many = List(5) { oneShot() }
        val capped = fixture(emptyList(), waiting = many, settings = AgentSettings(deliberationMaxPerCycle = 3))
        val report = capped.service.scan()
        assertEquals(5, report.waiting)
        assertEquals(3, report.started)
    }

    @Test
    fun inTheShadowStageEvenHeldSymbolsUseTheLowestOpinionPriority() {
        val f =
            fixture(listOf(opinion("0.81"), review(listOf("MOOD_AGAINST"), listOf("LONGER_CHART"), "-0.1"), opinion("0.75")), held = true)
        f.service.scan()
        assertEquals(3, f.llm.requests.size)
        // 그림자 단계: 엔진이 쓰는 한 번짜리 의견(P1)과 공시 판정(P2)을 앞지르지 않는다.
        assertTrue(f.llm.requests.all { it.work == AgentWork.OPINION_OTHER })
        verify {
            f.followUps.run(
                listOf(FollowUpRequest.LONGER_CHART),
                symbol,
                Market.KR,
                any(),
                AgentWork.OPINION_OTHER,
                trigger.toString(),
            )
        }
    }

    @Test
    fun disabledDeliberationDoesNothing() {
        val f = fixture(listOf(opinion("0.81")), settings = AgentSettings(deliberationEnabled = false))
        assertTrue(f.service.scan().skippedDisabled)
        assertTrue(f.llm.requests.isEmpty())
    }
}
