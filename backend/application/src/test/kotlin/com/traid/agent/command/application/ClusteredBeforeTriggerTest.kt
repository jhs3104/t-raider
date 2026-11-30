package com.traid.agent.command.application

import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.vo.EventRole
import com.traid.agent.command.domain.vo.FollowUpRequest
import com.traid.agent.command.domain.vo.FollowUpStatus
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.ClusterKindView
import com.traid.news.query.ClusterMembershipView
import com.traid.news.query.ClusterRoleView
import com.traid.news.query.EventClusterQuery
import com.traid.news.query.EventClusterView
import com.traid.news.query.LanguageView
import com.traid.news.query.PriorClusterView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals

/** ADR-0031 3절: 묶기 방식을 바꿀 때 그 전 방식이 이미 다룬 사건만 다시 부르지 않는다. */
class ClusteredBeforeTriggerTest {
    private val now = Instant.parse("2026-12-01T01:30:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val symbol = Symbol("005930")

    private val calls = AtomicInteger()
    private val llm =
        object : AgentLlm {
            override val modelId = "ollama:test"
            override val enabled = true

            override fun chat(request: LlmRequest): LlmReply {
                calls.incrementAndGet()
                return LlmReply.Failed(RejectionReason.TIMEOUT, 0)
            }
        }

    private fun cluster(
        kind: ClusterKindView,
        prior: PriorClusterView? = null,
        firstArticleId: UUID = UUID.randomUUID(),
        version: String = "cluster-v2",
    ) = EventClusterView(
        UUID.randomUUID(),
        Market.KR,
        symbol,
        kind,
        firstArticleId,
        now.minus(Duration.ofMinutes(30)),
        false,
        prior,
        version,
        now.minus(Duration.ofMinutes(29)),
        1,
    )

    private fun priorNew() = PriorClusterView(UUID.randomUUID(), firstArticleWasRepeat = false)

    private fun priorRepeat() = PriorClusterView(UUID.randomUUID(), firstArticleWasRepeat = true)

    private fun opinionCandidates(
        opened: List<EventClusterView>,
        consumed: Set<UUID>,
    ): Pair<List<UUID>, Collection<UUID>> {
        val clusters = mockk<EventClusterQuery>()
        every { clusters.openedSince(any(), any(), false) } returns opened
        val messages = mockk<AgentMessageRepository>(relaxed = true)
        val asked = slot<Collection<UUID>>()
        every { messages.consumedTriggerClusters(capture(asked)) } returns consumed
        val judgments = mockk<JudgmentQuery>(relaxed = true)
        val forArticles = mutableListOf<UUID>()
        every { judgments.forArticles(any()) } answers {
            forArticles += firstArg<Collection<UUID>>()
            emptyMap()
        }
        TradeOpinionUseCase(
            llm,
            clusters,
            judgments,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
            messages,
            mockk(relaxed = true),
            AgentSettings(),
            clock,
        ).scan()
        val firstToCluster = opened.associate { it.firstArticleId to it.id }
        return forArticles.map { firstToCluster.getValue(it) } to asked.captured
    }

    @Test
    fun opinionCandidatesKeepUnusedPriorNewAndDropUsedPriorNewAndPriorRepeat() {
        val fresh = cluster(ClusterKindView.NEWS)
        val unusedNew = cluster(ClusterKindView.NEWS, priorNew())
        val usedNew = cluster(ClusterKindView.NEWS, priorNew())
        val repeat = cluster(ClusterKindView.NEWS, priorRepeat())
        val opened = listOf(fresh, unusedNew, usedNew, repeat)

        val (candidates, asked) = opinionCandidates(opened, setOf(usedNew.priorCluster!!.clusterId))

        assertEquals(listOf(fresh.id, unusedNew.id), candidates)
        assertEquals(opened.map { it.id }.toSet() + opened.mapNotNull { it.priorCluster?.clusterId }, asked.toSet())
    }

    private fun disclosureService(
        opened: List<EventClusterView>,
        assessed: Set<UUID>,
    ): DisclosureReport {
        val clusters = mockk<EventClusterQuery>()
        every { clusters.openedSince(any(), ClusterKindView.DISCLOSURE, false) } returns opened
        val articles = mockk<ArticleQuery>()
        every { articles.byIds(any()) } answers { firstArg<Collection<UUID>>().map(::disclosureArticle) }
        val messages = mockk<AgentMessageRepository>()
        every { messages.assessedArticles(any(), any(), any()) } answers { firstArg<Collection<UUID>>().filter { it in assessed }.toSet() }
        val rejections = mockk<AgentRejectionRepository>(relaxed = true)
        every { rejections.attempts(any(), any()) } returns emptyMap()
        return AssessDisclosuresUseCase(llm, clusters, articles, { emptyMap() }, messages, rejections, AgentSettings(), clock)
            .assessPending()
    }

    private fun disclosureArticle(id: UUID) =
        ArticleView(
            id,
            "[삼성전자] 단일판매ㆍ공급계약체결",
            "단일판매ㆍ공급계약체결",
            "https://example.com/$id",
            SourceTypeView.DART,
            "삼성전자",
            now,
            setOf(symbol),
            Market.KR,
            LanguageView.KO,
            false,
            TargetPriorityView.HOLDING,
        )

    @Test
    fun aDisclosureWhoseFirstArticleOpenedAnUnassessedPriorClusterIsAssessed() {
        val report = disclosureService(listOf(cluster(ClusterKindView.DISCLOSURE, priorNew())), emptySet())
        assertEquals(DisclosureReport(1, 0, 1), report)
        assertEquals(1, calls.get())
    }

    @Test
    fun aDisclosureAlreadyAssessedUnderThePriorClusterIsNotAssessedAgainByArticleId() {
        val c = cluster(ClusterKindView.DISCLOSURE, priorNew())
        assertEquals(DisclosureReport(1, 0, 0), disclosureService(listOf(c), setOf(c.firstArticleId)))
        assertEquals(0, calls.get())
    }

    @Test
    fun aDisclosureWhoseFirstArticleWasAPriorRepeatIsSkipped() {
        assertEquals(DisclosureReport(0, 0, 0), disclosureService(listOf(cluster(ClusterKindView.DISCLOSURE, priorRepeat())), emptySet()))
        assertEquals(0, calls.get())
    }

    @Test
    fun theDisclosureFollowUpSkipsAPriorRepeatButChecksAPriorNew() {
        val repeat = cluster(ClusterKindView.DISCLOSURE, priorRepeat())
        val clusters = mockk<EventClusterQuery>()
        every { clusters.recentForSymbol(symbol, Market.KR, any(), any()) } returns listOf(repeat)
        val messages = mockk<AgentMessageRepository>()
        every { messages.assessedArticles(any(), any(), any()) } returns emptySet()
        val disclosures = mockk<AssessDisclosuresUseCase>()
        every { disclosures.assessForFollowUp(any(), any(), any()) } returns null
        val followUps = DeliberationFollowUps(mockk(), clusters, mockk(), messages, disclosures) { "ollama:test" }

        fun run() = followUps.run(listOf(FollowUpRequest.DISCLOSURE_CHECK), symbol, Market.KR, now, AgentWork.OPINION_OTHER, "t")!!.status

        assertEquals(FollowUpStatus.NOTHING_FOUND, run())
        verify(exactly = 0) { disclosures.assessForFollowUp(any(), any(), any()) }

        val unused = cluster(ClusterKindView.DISCLOSURE, priorNew())
        every { clusters.recentForSymbol(symbol, Market.KR, any(), any()) } returns listOf(repeat, unused)
        assertEquals(FollowUpStatus.UNAVAILABLE, run())
        verify(exactly = 1) { disclosures.assessForFollowUp(unused, any(), any()) }
    }

    @Test
    fun aRecentEventThatStartedInsideTheTriggerClusterIsNotListedTwice() {
        val sharedArticle = UUID.randomUUID()
        val trigger = cluster(ClusterKindView.NEWS, version = "cluster-v1")
        val sameEvent = cluster(ClusterKindView.NEWS, priorRepeat(), firstArticleId = sharedArticle)
        val other = cluster(ClusterKindView.NEWS)
        val clusters = mockk<EventClusterQuery>()
        every { clusters.recentForSymbol(symbol, Market.KR, any(), any()) } returns listOf(sameEvent, other)
        every { clusters.clusters(setOf(trigger.id)) } returns listOf(trigger)
        every { clusters.members(trigger.id) } returns
            listOf(trigger.firstArticleId, sharedArticle).map {
                ClusterMembershipView(trigger.id, it, Market.KR, symbol, ClusterRoleView.NEW, null, null, now)
            }
        val judgments = mockk<JudgmentQuery>(relaxed = true)
        every { judgments.forArticles(any()) } returns emptyMap()
        val messages = mockk<AgentMessageRepository>(relaxed = true)
        every { messages.latestMood(any(), any()) } returns null
        val builder =
            OpinionSnapshotBuilder(clusters, judgments, mockk(relaxed = true), { emptyMap() }, messages, { _, _ -> true }) { "ollama:test" }
        val facts = OpinionSnapshotBuilder.Facts(now, "jev", emptyList(), emptyList(), emptySet())

        val events = builder.build(symbol, Market.KR, trigger.id, setOf(trigger.id), facts).events

        assertEquals(listOf(trigger.id to EventRole.TRIGGER, other.id to EventRole.RECENT), events.map { it.clusterId to it.role })
    }
}
