package com.traid.insight.command.application

import com.traid.insight.command.domain.entity.GeopoliticsBriefing
import com.traid.insight.command.domain.vo.GeopoliticsCategory
import com.traid.insight.command.domain.vo.ImpactDirection
import com.traid.news.query.ArticleView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WriteBriefingsUseCaseTest {
    private val clock = Clock.fixed(NOW, ZoneOffset.UTC)

    private class StubWriter(
        override val enabled: Boolean = true,
    ) : BriefingWriter {
        val calls = mutableListOf<Pair<GeopoliticsCategory, List<ArticleView>>>()

        override fun write(
            category: GeopoliticsCategory,
            articles: List<ArticleView>,
        ): GeopoliticsBriefing? {
            calls += category to articles
            return GeopoliticsBriefing(
                category,
                "요약",
                ImpactDirection.NEGATIVE,
                ImpactDirection.NEUTRAL,
                articles.map { it.id },
                NOW,
                "ollama:m",
                "ollama-briefing-v1",
            )
        }
    }

    private val repo = FakeBriefings()

    @Test
    fun briefingSkippedWithoutArticles() {
        val writer = StubWriter()
        val articles = FakeArticles(listOf(article("금리 동결", TargetPriorityView.HOLDING), article("날씨", TargetPriorityView.MARKET_KEYWORD)))
        val report = WriteBriefingsUseCase(articles, writer, repo, clock).writePending()
        assertTrue(writer.calls.isEmpty())
        assertEquals(0, report.written)
    }

    @Test
    fun marketWideKisAndYonhapStyleItemsFeedTheBriefings() {
        val kis = article("연준 금리 동결 전망", TargetPriorityView.MARKET_KEYWORD).copy(sourceType = SourceTypeView.KIS_NEWS_KR, url = "")
        val yonhap = article("유가 급등에 환율 상승", TargetPriorityView.MARKET_KEYWORD).copy(sourceType = SourceTypeView.YONHAP_RSS)
        val writer = StubWriter()
        WriteBriefingsUseCase(FakeArticles(listOf(kis, yonhap)), writer, repo, clock).writePending()
        assertTrue(
            writer.calls
                .single { it.first == GeopoliticsCategory.RATES }
                .second
                .any { it.id == kis.id },
        )
        assertTrue(writer.calls.flatMap { it.second }.any { it.id == yonhap.id })
    }

    @Test
    fun selectsMarketKeywordArticlesByCategoryKeywordMax15NewestFirst() {
        val rates = (1..20).map { article("연준 금리 $it", TargetPriorityView.MARKET_KEYWORD, NOW.minusSeconds(it * 60L)) }
        val oil = article("유가 급등", TargetPriorityView.MARKET_KEYWORD)
        val writer = StubWriter()
        val report = WriteBriefingsUseCase(FakeArticles(rates + oil), writer, repo, clock).writePending()
        assertEquals(2, report.written)
        val ratesCall = writer.calls.single { it.first == GeopoliticsCategory.RATES }.second
        assertEquals(rates.take(15).map { it.id }, ratesCall.map { it.id })
        assertEquals(
            listOf(oil.id),
            writer.calls
                .single { it.first == GeopoliticsCategory.OIL }
                .second
                .map { it.id },
        )
    }

    @Test
    fun briefingRecordsModelAndPromptVersion() {
        val a = article("관세 인상", TargetPriorityView.MARKET_KEYWORD)
        WriteBriefingsUseCase(FakeArticles(listOf(a)), StubWriter(), repo, clock).writePending()
        val b = repo.saved.single()
        assertEquals(GeopoliticsCategory.TRADE, b.category)
        assertEquals("ollama:m", b.modelId)
        assertEquals("ollama-briefing-v1", b.promptVersion)
        assertEquals(listOf(a.id), b.sourceArticleIds)
    }

    @Test
    fun disabledWriterDoesNothing() {
        val articles = FakeArticles(listOf(article("관세", TargetPriorityView.MARKET_KEYWORD)))
        WriteBriefingsUseCase(articles, StubWriter(enabled = false), repo, clock).writePending()
        assertEquals(0, articles.calls)
    }

    @Test
    fun runStopsAfterThreeConsecutiveFailures() {
        // 키워드가 있는 카테고리 다섯 개에 기사를 하나씩 둔다.
        val titles = listOf("금리 인상", "환율 급등", "전쟁 확대", "관세 부과", "유가 하락")
        val articles = FakeArticles(titles.map { article(it, TargetPriorityView.MARKET_KEYWORD) })
        val failing =
            object : BriefingWriter {
                override val enabled = true
                var calls = 0

                override fun write(
                    category: GeopoliticsCategory,
                    articles: List<ArticleView>,
                ): GeopoliticsBriefing? {
                    calls++
                    error("connection refused")
                }
            }
        val report = WriteBriefingsUseCase(articles, failing, repo, clock).writePending()
        assertEquals(3, failing.calls)
        assertEquals(3, report.failed)
        assertTrue(report.stopped)
        assertTrue(repo.saved.isEmpty())
    }
}
