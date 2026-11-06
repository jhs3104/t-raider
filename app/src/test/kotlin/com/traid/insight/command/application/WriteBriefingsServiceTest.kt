package com.traid.insight.command.application

import com.traid.insight.command.domain.GeopoliticsBriefing
import com.traid.insight.command.domain.GeopoliticsCategory
import com.traid.insight.command.domain.ImpactDirection
import com.traid.news.query.ArticleView
import com.traid.news.query.TargetPriorityView
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WriteBriefingsServiceTest {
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
        val report = WriteBriefingsService(articles, writer, repo, clock).writePending()
        assertTrue(writer.calls.isEmpty())
        assertEquals(0, report.written)
    }

    @Test
    fun selectsMarketKeywordArticlesByCategoryKeywordMax15NewestFirst() {
        val rates = (1..20).map { article("연준 금리 $it", TargetPriorityView.MARKET_KEYWORD, NOW.minusSeconds(it * 60L)) }
        val oil = article("유가 급등", TargetPriorityView.MARKET_KEYWORD)
        val writer = StubWriter()
        val report = WriteBriefingsService(FakeArticles(rates + oil), writer, repo, clock).writePending()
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
        WriteBriefingsService(FakeArticles(listOf(a)), StubWriter(), repo, clock).writePending()
        val b = repo.saved.single()
        assertEquals(GeopoliticsCategory.TRADE, b.category)
        assertEquals("ollama:m", b.modelId)
        assertEquals("ollama-briefing-v1", b.promptVersion)
        assertEquals(listOf(a.id), b.sourceArticleIds)
    }

    @Test
    fun disabledWriterDoesNothing() {
        val articles = FakeArticles(listOf(article("관세", TargetPriorityView.MARKET_KEYWORD)))
        WriteBriefingsService(articles, StubWriter(enabled = false), repo, clock).writePending()
        assertEquals(0, articles.calls)
    }
}
