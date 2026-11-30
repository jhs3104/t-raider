package com.traid.news.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.EventCluster
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.command.domain.service.EmbeddingClusterPolicyService
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterRole
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.OpenCluster
import com.traid.news.command.domain.vo.SourceType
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClusterArticlesByEmbeddingUseCaseTest {
    private val now = Instant.parse("2026-11-24T03:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val samsung = ClusterTarget(Market.KR, Symbol("005930"))
    private val v2 = EmbeddingClusterPolicyService.ALGORITHM_VERSION
    private val clusters = mockk<EventClusterRepository>(relaxed = true)
    private val embeddings = mockk<TitleEmbeddingStore>(relaxed = true)
    private val saved = mutableListOf<ClusterAssignment>()

    private fun article(
        n: Int,
        title: String,
        at: Instant,
    ) = ClusterArticle(
        UUID.fromString("00000000-0000-0000-0000-%012d".format(n)),
        SourceType.KIS_NEWS_KR,
        ArticleKind.NEWS,
        Language.KO,
        title,
        "",
        "https://news.example/$n",
        at,
    )

    private fun useCase() = ClusterArticlesByEmbeddingUseCase(clusters, embeddings, { mapOf(Symbol("005930") to "삼성전자") }, clock)

    private fun stubSave() {
        every { clusters.save(any()) } answers { saved += firstArg<List<ClusterAssignment>>() }
    }

    @Test
    fun readsOnlyArticlesNotYetInClusterV2AndSendsTheV1NormalizedTitles() {
        val a = article(1, "[속보] 삼성전자, 4분기 영업이익 10조 돌파(종합)", now.minusSeconds(600))
        every { clusters.unclustered(any(), any(), v2) } returns listOf(a to listOf(samsung))
        every { clusters.openClusters(samsung, ArticleKind.NEWS, any(), v2) } returns emptyList()
        every { embeddings.nearest(any(), any(), any()) } returns emptyList()
        stubSave()
        val added = slot<List<TitleEmbeddingEntry>>()
        every { embeddings.add(capture(added)) } returns Unit

        val report = useCase().clusterPending()

        assertEquals(ClusterReport(1, 1, 0, 0), report)
        assertEquals(listOf("4분기 영업이익 10조 돌파"), added.captured.map { it.text })
        assertEquals(TitleEmbeddingEntry(a.id, samsung, ArticleKind.NEWS, a.publishedAt, "4분기 영업이익 10조 돌파"), added.captured.single())
        verify {
            embeddings.nearest(
                added.captured.single(),
                a.publishedAt.minus(Duration.ofHours(48)),
                EmbeddingClusterPolicyService.NEIGHBORS,
            )
        }
        assertTrue(saved.all { it.member.algorithmVersion == v2 })
        verify(exactly = 0) { clusters.unclustered(any(), any(), "cluster-v1") }
    }

    @Test
    fun aNeighborAlreadyInClusterV2JoinsItsCluster() {
        val first = article(1, "삼성전자 실적 서프라이즈", now.minusSeconds(3600))
        val a = article(2, "삼전 4분기 영업익 10조", now.minusSeconds(600))
        val cluster = EventCluster(UUID.randomUUID(), samsung, ArticleKind.NEWS, first.id, first.publishedAt, v2, first.publishedAt)
        every { clusters.unclustered(any(), any(), v2) } returns listOf(a to listOf(samsung))
        every { clusters.openClusters(samsung, ArticleKind.NEWS, any(), v2) } returns
            listOf(OpenCluster(cluster, listOf(first), first.publishedAt))
        every { embeddings.nearest(any(), any(), any()) } returns listOf(TitleEmbeddingMatch(first.id, 0.9), TitleEmbeddingMatch(a.id, 1.0))
        every { clusters.clustersOf(any(), samsung, v2) } answers
            { firstArg<Collection<UUID>>().filter { it == first.id }.associateWith { cluster.id } }
        stubSave()

        val report = useCase().clusterPending()

        assertEquals(ClusterReport(1, 0, 1, 0), report)
        val member = saved.single().member
        assertEquals(ClusterRole.REPEAT, member.role)
        assertEquals(cluster.id, member.clusterId)
        assertEquals(first.id, member.matchedArticleId)
        assertEquals(0.9, member.similarity)
    }

    @Test
    fun anArticleWhoseSearchFailsIsNotClusteredAndOthersStillAre() {
        val bad = article(1, "검색이 실패하는 제목", now.minusSeconds(900))
        val good = article(2, "잘 되는 제목", now.minusSeconds(600))
        every { clusters.unclustered(any(), any(), v2) } returns listOf(bad to listOf(samsung), good to listOf(samsung))
        every { clusters.openClusters(any(), any(), any(), v2) } returns emptyList()
        every { embeddings.nearest(match { it.articleId == bad.id }, any(), any()) } throws IllegalStateException("500")
        every { embeddings.nearest(match { it.articleId == good.id }, any(), any()) } returns emptyList()
        stubSave()

        val report = useCase().clusterPending()

        assertEquals(ClusterReport(2, 1, 0, 1), report)
        assertEquals(listOf(good.id), saved.map { it.member.articleId })
    }

    @Test
    fun whenAddingEmbeddingsFailsNoNewsIsClustered() {
        val a = article(1, "제목", now.minusSeconds(600))
        every { clusters.unclustered(any(), any(), v2) } returns listOf(a to listOf(samsung))
        every { embeddings.add(any()) } throws IllegalStateException("connection refused")
        stubSave()

        val report = useCase().clusterPending()

        assertEquals(ClusterReport(1, 0, 0, 1), report)
        assertTrue(saved.isEmpty())
        verify(exactly = 0) { embeddings.nearest(any(), any(), any()) }
    }

    @Test
    fun aTitleThatIsOnlyTheTargetNameIsNotEmbeddedAndOpensItsOwnCluster() {
        val a = article(1, "[특징주] 삼성전자", now.minusSeconds(600))
        every { clusters.unclustered(any(), any(), v2) } returns listOf(a to listOf(samsung))
        every { clusters.openClusters(any(), any(), any(), v2) } returns emptyList()
        val added = slot<List<TitleEmbeddingEntry>>()
        every { embeddings.add(capture(added)) } returns Unit
        stubSave()

        val report = useCase().clusterPending()

        assertEquals(ClusterReport(1, 1, 0, 0), report)
        assertTrue(added.captured.isEmpty())
        verify(exactly = 0) { embeddings.nearest(any(), any(), any()) }
    }

    @Test
    fun disclosuresDoNotUseEmbeddings() {
        val d =
            ClusterArticle(
                UUID.randomUUID(),
                SourceType.DART,
                ArticleKind.DISCLOSURE,
                Language.KO,
                "삼성전자 공시",
                "주요사항보고서",
                "https://dart.example/1",
                now.minusSeconds(600),
            )
        every { clusters.unclustered(any(), any(), v2) } returns listOf(d to listOf(samsung))
        every { clusters.openClusters(samsung, ArticleKind.DISCLOSURE, any(), v2) } returns emptyList()
        stubSave()

        val report = useCase().clusterPending()

        assertEquals(ClusterReport(1, 1, 0, 0), report)
        verify(exactly = 0) { embeddings.nearest(any(), any(), any()) }
        assertEquals(v2, saved.single().cluster!!.algorithmVersion)
    }
}
