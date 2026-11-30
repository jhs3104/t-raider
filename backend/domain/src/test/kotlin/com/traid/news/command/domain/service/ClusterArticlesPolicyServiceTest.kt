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
import kotlin.test.assertTrue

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
                ClusterArticlesPolicyService.ALGORITHM_VERSION,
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
    ) = ClusterArticlesPolicyService.assign(a, target, open.toList(), if (target.symbol == null) emptyList() else remove, t0) { id(9999) }

    @Test
    fun normalizationStripsTagsEditionMarksTheTargetNameAndPunctuation() {
        assertEquals(
            "4분기 영업이익 10조 돌파",
            TitleNormalizerService.normalize("[속보] 삼성전자(005930), 4분기 영업이익 10조 돌파(종합2보)", remove),
        )
        assertEquals("반도체 수출 급증", TitleNormalizerService.normalize("<특징주> ［단독］ 반도체 수출 급증 (1보)!!", emptyList()))
        // NFKC: 전각 문자는 반각으로, 대문자는 소문자로.
        assertEquals("nvda beats", TitleNormalizerService.normalize("ＮＶＤＡ Beats", emptyList()))
    }

    @Test
    fun koreanUsesCharacterBigramJaccardAndEnglishUsesWordsWithoutStopwords() {
        val a = TitleNormalizerService.normalize("4분기 영업이익 10조 돌파", remove)
        val b = TitleNormalizerService.normalize("4분기 영업이익 10조 넘어", remove)
        val s = TitleSimilarityService.similarity(a, b, Language.KO)
        assertTrue(s > 0.5, "similar Korean titles: $s")
        assertEquals(0.0, TitleSimilarityService.similarity("반도체 수출", "원전 수주", Language.KO))
        // 불용어(the, of)는 세지 않는다: {nvidia, beats, estimates} vs {nvidia, beats, estimates, again}
        assertEquals(0.75, TitleSimilarityService.similarity("nvidia beats the estimates", "nvidia beats estimates of again", Language.EN))
    }

    @Test
    fun titlesShorterThanFourCharactersMatchOnlyWhenIdentical() {
        assertEquals(1.0, TitleSimilarityService.similarity("상한가", "상한가", Language.KO))
        assertEquals(0.0, TitleSimilarityService.similarity("상한가", "하한가", Language.KO))
    }

    @Test
    fun theFirstArticleOpensANewClusterAndASimilarOneIsARepeat() {
        val first = article("[속보] 삼성전자, 4분기 영업이익 10조 돌파")
        val opened = assign(first, samsung)
        assertEquals(ClusterRole.NEW, opened.member.role)
        assertNotNull(opened.cluster)
        assertNull(opened.member.similarity)

        val second = article("삼성전자 4분기 영업이익 10조 돌파(종합)", t0.plus(Duration.ofHours(1)))
        val repeat = assign(second, samsung, openOf(samsung, first))
        assertEquals(ClusterRole.REPEAT, repeat.member.role)
        assertNull(repeat.cluster)
        assertEquals(first.id, repeat.member.matchedArticleId)
        assertTrue(repeat.member.similarity!! >= ClusterArticlesPolicyService.JOIN_SIMILARITY)
    }

    @Test
    fun theSameUrlIsTheSameEventWhateverTheTitle() {
        val first = article("완전히 다른 제목 하나", url = "https://same/1")
        val second = article("전혀 무관한 제목 둘", t0.plusSeconds(60), url = "https://same/1")
        val r = assign(second, samsung, openOf(samsung, first))
        assertEquals(ClusterRole.REPEAT, r.member.role)
        assertEquals(1.0, r.member.similarity)
    }

    @Test
    fun anAmbiguousPairJoinsOnlyWithinSixHoursOfTheLastMember() {
        // 2-gram Jaccard가 0.3~0.5 사이인 두 제목
        val a = "반도체 공장 증설 발표"
        val b = "반도체 공장 투자 계획"
        val s = TitleSimilarityService.similarity(TitleNormalizerService.normalize(a), TitleNormalizerService.normalize(b), Language.KO)
        assertTrue(s >= 0.3 && s < 0.5, "ambiguous similarity expected, got $s")
        val first = article(a)
        val near = article(b, t0.plus(Duration.ofHours(5)))
        assertEquals(ClusterRole.REPEAT, assign(near, samsung, openOf(samsung, first)).member.role)
        val far = article(b, t0.plus(Duration.ofHours(7)))
        assertEquals(ClusterRole.NEW, assign(far, samsung, openOf(samsung, first)).member.role)
    }

    @Test
    fun clustersCloseAfterFortyEightHoursForStocksAndTwelveForTheWholeMarket() {
        val first = article("삼성전자 4분기 영업이익 10조 돌파")
        val late = article("삼성전자 4분기 영업이익 10조 돌파", t0.plus(Duration.ofHours(49)))
        assertEquals(ClusterRole.NEW, assign(late, samsung, openOf(samsung, first)).member.role)
        val m1 = article("코스피 2600선 회복 외국인 매수")
        val m2 = article("코스피 2600선 회복 외국인 매수", t0.plus(Duration.ofHours(13)))
        assertEquals(ClusterRole.NEW, assign(m2, krMarket, openOf(krMarket, m1)).member.role)
        val m3 = article("코스피 2600선 회복 외국인 매수", t0.plus(Duration.ofHours(11)))
        assertEquals(ClusterRole.REPEAT, assign(m3, krMarket, openOf(krMarket, m1)).member.role)
    }

    @Test
    fun whenSeveralClustersMatchTheHigherSimilarityWinsThenTheEarlierOpened() {
        val x = article("삼성전자 4분기 영업이익 10조 돌파")
        val y = article("삼성전자 4분기 영업이익 10조 돌파 전망", t0.plusSeconds(10))
        val early = openOf(samsung, x)
        val later = openOf(samsung, y)
        val same = article("삼성전자 4분기 영업이익 10조 돌파", t0.plusSeconds(60))
        assertEquals(early.cluster.id, assign(same, samsung, later, early).member.clusterId)
        // 같은 유사도면 먼저 열린 묶음
        val twin = openOf(samsung, article("삼성전자 4분기 영업이익 10조 돌파", t0.plusSeconds(30)))
        assertEquals(early.cluster.id, assign(same, samsung, twin, early).member.clusterId)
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
        assertEquals(ClusterRole.NEW, assign(article("삼성전자 자사주 매입 결정"), samsung, openOf(hynix, news)).member.role)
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
    fun theSameInputAlwaysGivesTheSameAssignment() {
        val first = article("삼성전자 4분기 영업이익 10조 돌파")
        val second = article("삼성전자 4분기 영업이익 10조 돌파(종합)", t0.plusSeconds(100))
        val open = openOf(samsung, first)
        assertEquals(assign(second, samsung, open), assign(second, samsung, open))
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
