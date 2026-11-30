package com.traid.news.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.domain.entity.EventCluster
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterRole
import com.traid.news.command.domain.vo.ClusterTarget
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

class ClusterArticlesPolicyServiceTest {
    private val t0 = Instant.parse("2026-11-24T00:00:00Z")
    private val samsung = ClusterTarget(Market.KR, Symbol("005930"))
    private val krMarket = ClusterTarget(Market.KR, null)
    private val remove = listOf("005930", "삼성전자")
    private var seq = 0

    private fun id(n: Int) = UUID.fromString("00000000-0000-0000-0000-%012d".format(n))

    private fun article(
        title: String,
        at: Instant = t0,
        url: String = "https://news.example/${seq++}",
        language: Language = Language.KO,
        source: SourceType = SourceType.KIS_NEWS_KR,
        kind: ArticleKind = ArticleKind.NEWS,
        summary: String = "",
    ) = ClusterArticle(id(++seq), source, kind, language, title, summary, url, at)

    private fun openOf(
        target: ClusterTarget,
        vararg members: ClusterArticle,
        kind: ArticleKind = members.first().kind,
    ): OpenCluster {
        val first = members.minByOrNull { it.publishedAt }!!
        return OpenCluster(
            EventCluster(
                id(1000 + seq++),
                target,
                kind,
                first.id,
                first.publishedAt,
                EmbeddingClusterPolicyService.ALGORITHM_VERSION,
                first.publishedAt,
            ),
            members.toList(),
            members.maxOf { it.publishedAt },
        )
    }

    private fun assign(
        a: ClusterArticle,
        target: ClusterTarget,
        vararg open: OpenCluster,
    ) = ClusterArticlesPolicyService.assignDisclosure(EmbeddingClusterPolicyService.ALGORITHM_VERSION, a, target, open.toList(), t0) {
        id(9999)
    }

    @Test
    fun normalizationStripsTagsEditionMarksTheTargetNameAndPunctuation() {
        assertEquals(
            "4분기 영업이익 10조 돌파",
            TitleNormalizerService.normalize("[속보] 삼성전자(005930), 4분기 영업이익 10조 돌파(종합2보)", remove),
        )
        assertEquals("반도체 수출 급증", TitleNormalizerService.normalize("<특징주> ［단독］ 반도체 수출 급증 (1보)!!", emptyList()))
        assertEquals("nvda beats", TitleNormalizerService.normalize("ＮＶＤＡ Beats", emptyList()))
    }

    @Test
    fun clustersStayOpenFortyEightHoursForStocksTwelveForTheWholeMarketAndThirtyDaysForDisclosures() {
        assertEquals(Duration.ofHours(48), ClusterArticlesPolicyService.openWindow(samsung, ArticleKind.NEWS))
        assertEquals(Duration.ofHours(12), ClusterArticlesPolicyService.openWindow(krMarket, ArticleKind.NEWS))
        assertEquals(Duration.ofDays(30), ClusterArticlesPolicyService.openWindow(samsung, ArticleKind.DISCLOSURE))
    }

    @Test
    fun newsAndDisclosuresAreNeverMixedAndOtherTargetsAreIgnored() {
        val news = article("삼성전자 자사주 매입 결정")
        val disclosure =
            article(
                "[삼성전자] 자기주식취득결정",
                source = SourceType.DART,
                kind = ArticleKind.DISCLOSURE,
                summary = "자기주식취득결정",
            )
        assertEquals(ClusterRole.NEW, assign(disclosure, samsung, openOf(samsung, news)).member.role)
        val hynix = ClusterTarget(Market.KR, Symbol("000660"))
        val again = disclosure.copy(id = id(602), publishedAt = t0.plusSeconds(60))
        assertEquals(ClusterRole.NEW, assign(again, samsung, openOf(hynix, disclosure)).member.role)
    }

    @Test
    fun dartDisclosuresMatchOnTheReportNameWithoutCorrectionTagsWithinThirtyDays() {
        val original =
            article("[삼성전자] 단일판매ㆍ공급계약체결", source = SourceType.DART, kind = ArticleKind.DISCLOSURE, summary = "단일판매ㆍ공급계약체결")
        val corrected =
            article(
                "[삼성전자] [기재정정]단일판매ㆍ공급계약체결",
                t0.plus(Duration.ofDays(10)),
                source = SourceType.DART,
                kind = ArticleKind.DISCLOSURE,
                summary = "[기재정정]단일판매ㆍ공급계약체결",
            )
        val r = assign(corrected, samsung, openOf(samsung, original))
        assertEquals(ClusterRole.REPEAT, r.member.role)
        assertEquals(1.0, r.member.similarity)
        val tooLate = corrected.copy(id = id(777), publishedAt = t0.plus(Duration.ofDays(31)))
        assertEquals(ClusterRole.NEW, assign(tooLate, samsung, openOf(samsung, original)).member.role)
    }

    @Test
    fun edgarFilingsMatchOnFormAndDescriptionWithinThreeDays() {
        val nvda = ClusterTarget(Market.US, Symbol("NVDA"))
        val first =
            article("[NVDA] 8-K Current report", language = Language.EN, source = SourceType.EDGAR, kind = ArticleKind.DISCLOSURE)
        val second = first.copy(id = id(501), publishedAt = t0.plus(Duration.ofDays(2)), url = "https://sec/2")
        assertEquals(ClusterRole.REPEAT, assign(second, nvda, openOf(nvda, first)).member.role)
        val fourDays = first.copy(id = id(502), publishedAt = t0.plus(Duration.ofDays(4)), url = "https://sec/3")
        assertEquals(ClusterRole.NEW, assign(fourDays, nvda, openOf(nvda, first)).member.role)
        val otherForm = first.copy(id = id(503), title = "[NVDA] 10-Q Quarterly report", url = "https://sec/4")
        assertEquals(ClusterRole.NEW, assign(otherForm, nvda, openOf(nvda, first)).member.role)
    }

    @Test
    fun theFirstDisclosureOpensANewClusterAndTheSameInputAlwaysGivesTheSameAssignment() {
        val first =
            article("[삼성전자] 자기주식취득결정", source = SourceType.DART, kind = ArticleKind.DISCLOSURE, summary = "자기주식취득결정")
        val opened = assign(first, samsung)
        assertEquals(ClusterRole.NEW, opened.member.role)
        assertNotNull(opened.cluster)
        assertNull(opened.member.similarity)
        assertEquals("cluster-v2", opened.member.algorithmVersion)
        val second = first.copy(id = id(601), publishedAt = t0.plusSeconds(100), url = "https://dart/2")
        val open = openOf(samsung, first)
        assertEquals(assign(second, samsung, open), assign(second, samsung, open))
        assertEquals(first.id, assign(second, samsung, open).member.matchedArticleId)
    }

    @Test
    fun targetsAreOnePerSymbolOrTheWholeMarket() {
        assertEquals(listOf(krMarket), ClusterArticlesPolicyService.targetsOf(emptySet(), null))
        assertEquals(
            listOf(ClusterTarget(Market.KR, Symbol("000660")), samsung),
            ClusterArticlesPolicyService.targetsOf(setOf(Symbol("005930"), Symbol("000660")), Market.KR),
        )
    }
}
