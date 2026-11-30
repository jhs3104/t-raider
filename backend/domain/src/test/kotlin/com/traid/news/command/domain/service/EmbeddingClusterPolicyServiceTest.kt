package com.traid.news.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.EventCluster
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterRole
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.EmbeddingNeighbor
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.OpenCluster
import com.traid.news.command.domain.vo.SourceType
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** ADR-0030 4절: cluster-v2 배정 규칙. */
class EmbeddingClusterPolicyServiceTest {
    private val t0 = Instant.parse("2026-11-24T00:00:00Z")
    private val samsung = ClusterTarget(Market.KR, Symbol("005930"))
    private val krMarket = ClusterTarget(Market.KR, null)
    private val remove = listOf("005930", "삼성전자")
    private var seq = 0

    private fun id(n: Int) = UUID.fromString("00000000-0000-0000-0000-%012d".format(n))

    private fun article(
        at: Instant = t0,
        url: String = "https://news.example/${seq++}",
        kind: ArticleKind = ArticleKind.NEWS,
        source: SourceType = SourceType.KIS_NEWS_KR,
        title: String = "삼성전자 4분기 영업이익 10조",
        summary: String = "",
    ) = ClusterArticle(id(++seq), source, kind, Language.KO, title, summary, url, at)

    private fun openOf(
        target: ClusterTarget,
        vararg members: ClusterArticle,
        opened: Instant = members.minOf { it.publishedAt },
    ): OpenCluster {
        val first = members.minByOrNull { it.publishedAt }!!
        return OpenCluster(
            EventCluster(
                id(1000 + seq++),
                target,
                members.first().kind,
                first.id,
                opened,
                EmbeddingClusterPolicyService.ALGORITHM_VERSION,
                opened,
            ),
            members.toList(),
            members.maxOf { it.publishedAt },
        )
    }

    private fun near(
        cluster: OpenCluster,
        member: ClusterArticle,
        similarity: Double,
    ) = EmbeddingNeighbor(member.id, cluster.cluster.id, similarity)

    private fun assign(
        a: ClusterArticle,
        target: ClusterTarget,
        open: List<OpenCluster>,
        neighbors: List<EmbeddingNeighbor>,
    ) = EmbeddingClusterPolicyService.assign(a, target, open, neighbors, remove, t0) { id(9999) }

    @Test
    fun theEmbeddingTextIsTheClusterV1NormalizedTitle() {
        val title = "[속보] 삼성전자(005930), 4분기 영업이익 10조 돌파(종합2보)"
        assertEquals(TitleNormalizerService.normalize(title, remove), EmbeddingClusterPolicyService.embeddingText(title, remove))
        assertEquals("4분기 영업이익 10조 돌파", EmbeddingClusterPolicyService.embeddingText(title, remove))
    }

    @Test
    fun atOrAboveTheHighThresholdJoinsWithoutTimeCondition() {
        val m = article(at = t0)
        val c = openOf(samsung, m)
        val a = article(at = t0.plus(Duration.ofHours(30)))

        val r = assign(a, samsung, listOf(c), listOf(near(c, m, 0.85)))

        assertNull(r.cluster)
        assertEquals(ClusterRole.REPEAT, r.member.role)
        assertEquals(c.cluster.id, r.member.clusterId)
        assertEquals(0.85, r.member.similarity)
        assertEquals(m.id, r.member.matchedArticleId)
        assertEquals("cluster-v2", r.member.algorithmVersion)
    }

    @Test
    fun betweenTheThresholdsJoinsOnlyWithinSixHoursOfTheLastMember() {
        val m = article(at = t0)
        val c = openOf(samsung, m)

        val within = assign(article(at = t0.plus(Duration.ofHours(6))), samsung, listOf(c), listOf(near(c, m, 0.75)))
        assertEquals(ClusterRole.REPEAT, within.member.role)

        val after = assign(article(at = t0.plus(Duration.ofHours(6)).plusSeconds(1)), samsung, listOf(c), listOf(near(c, m, 0.84)))
        assertEquals(ClusterRole.NEW, after.member.role)
        assertNotNull(after.cluster)
        assertEquals("cluster-v2", after.cluster!!.algorithmVersion)
        assertNull(after.member.similarity)
    }

    @Test
    fun belowTheLowThresholdOpensANewCluster() {
        val m = article(at = t0)
        val c = openOf(samsung, m)

        val r = assign(article(at = t0.plusSeconds(60)), samsung, listOf(c), listOf(near(c, m, 0.7499)))

        assertEquals(ClusterRole.NEW, r.member.role)
        assertEquals(id(9999), r.member.clusterId)
    }

    @Test
    fun theSameUrlCountsAsOneEvenWithoutANeighbor() {
        val m = article(at = t0, url = "https://news.example/same")
        val c = openOf(samsung, m)

        val r = assign(article(at = t0.plus(Duration.ofHours(20)), url = "https://news.example/same"), samsung, listOf(c), emptyList())

        assertEquals(ClusterRole.REPEAT, r.member.role)
        assertEquals(1.0, r.member.similarity)
        assertEquals(m.id, r.member.matchedArticleId)
    }

    @Test
    fun theHighestSimilarityWinsAndTiesGoToTheClusterOpenedFirst() {
        val m1 = article(at = t0)
        val m2 = article(at = t0.plusSeconds(60))
        val older = openOf(samsung, m1, opened = t0)
        val newer = openOf(samsung, m2, opened = t0.plusSeconds(60))
        val a = article(at = t0.plusSeconds(120))

        val best = assign(a, samsung, listOf(older, newer), listOf(near(older, m1, 0.86), near(newer, m2, 0.92)))
        assertEquals(newer.cluster.id, best.member.clusterId)

        val tie = assign(a, samsung, listOf(newer, older), listOf(near(newer, m2, 0.9), near(older, m1, 0.9)))
        assertEquals(older.cluster.id, tie.member.clusterId)
    }

    @Test
    fun aClusterUsesItsBestNeighbor() {
        val m1 = article(at = t0)
        val m2 = article(at = t0.plusSeconds(60))
        val c = openOf(samsung, m1, m2)

        val r = assign(article(at = t0.plusSeconds(120)), samsung, listOf(c), listOf(near(c, m1, 0.5), near(c, m2, 0.88)))

        assertEquals(0.88, r.member.similarity)
        assertEquals(m2.id, r.member.matchedArticleId)
    }

    @Test
    fun clustersOutsideTheOpenWindowAreIgnored() {
        val m = article(at = t0)
        val stock = openOf(samsung, m)
        val stockLate =
            assign(article(at = t0.plus(Duration.ofHours(48)).plusSeconds(1)), samsung, listOf(stock), listOf(near(stock, m, 0.99)))
        assertEquals(ClusterRole.NEW, stockLate.member.role)
        val stockEdge = assign(article(at = t0.plus(Duration.ofHours(48))), samsung, listOf(stock), listOf(near(stock, m, 0.99)))
        assertEquals(ClusterRole.REPEAT, stockEdge.member.role)

        val wide = openOf(krMarket, m)
        val wideLate =
            assign(article(at = t0.plus(Duration.ofHours(12)).plusSeconds(1)), krMarket, listOf(wide), listOf(near(wide, m, 0.99)))
        assertEquals(ClusterRole.NEW, wideLate.member.role)
    }

    @Test
    fun neighborsOfAnotherTargetOrUnknownClusterAreIgnored() {
        val m = article(at = t0)
        val other = openOf(ClusterTarget(Market.KR, Symbol("000660")), m)

        val r = assign(article(at = t0.plusSeconds(60)), samsung, listOf(other), listOf(near(other, m, 0.99)))
        assertEquals(ClusterRole.NEW, r.member.role)

        val orphan = assign(article(at = t0.plusSeconds(60)), samsung, emptyList(), listOf(EmbeddingNeighbor(m.id, id(4242), 0.99)))
        assertEquals(ClusterRole.NEW, orphan.member.role)
    }

    @Test
    fun disclosuresKeepTheClusterV1KeyRuleUnderClusterV2() {
        val first = article(kind = ArticleKind.DISCLOSURE, source = SourceType.DART, title = "삼성전자 공시", summary = "주요사항보고서(자기주식취득결정)")
        val c = openOf(samsung, first)
        val corrected =
            article(
                at = t0.plus(Duration.ofDays(2)),
                kind = ArticleKind.DISCLOSURE,
                source = SourceType.DART,
                title = "전혀 다른 제목",
                summary = "[기재정정]주요사항보고서(자기주식취득결정)",
            )

        val r = assign(corrected, samsung, listOf(c), emptyList())

        assertEquals(ClusterRole.REPEAT, r.member.role)
        assertEquals(1.0, r.member.similarity)
        assertEquals("cluster-v2", r.member.algorithmVersion)
    }
}
