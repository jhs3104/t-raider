package com.traid.evaluation.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.command.domain.entity.ArticleLabel
import com.traid.evaluation.command.domain.repository.ArticleLabelRepository
import com.traid.evaluation.command.domain.vo.LabelTarget
import com.traid.evaluation.query.LabelQueueItemView
import com.traid.evaluation.query.LabelValueView
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.ListedStockView
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelCheckUseCaseTest {
    private val now = Instant.parse("2026-11-19T03:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val samsung = Symbol("005930")
    private val nvda = Symbol("NVDA")

    private val articles = mutableMapOf<UUID, ArticleView>()
    private val judgmentList = mutableListOf<JudgmentView>()
    private val labels = MemoryLabels()

    private val judgments =
        object : JudgmentQuery {
            override fun forArticles(ids: Collection<UUID>) = judgmentList.filter { it.articleId in ids }.groupBy { it.articleId }

            override fun primaryModelId() = "jev"

            override fun byIds(ids: Collection<UUID>) = judgmentList.filter { it.id in ids }

            override fun all(
                from: Instant,
                to: Instant,
            ) = judgmentList.filter { it.judgedAt >= from && it.judgedAt < to }
        }
    private val news =
        object : ArticleQuery {
            override fun recentCandidates(
                since: Instant,
                limit: Int,
            ) = emptyList<ArticleView>()

            override fun byIds(ids: Collection<UUID>) = ids.mapNotNull { articles[it] }

            override fun recent(
                filter: ArticleFilter,
                page: Int,
                size: Int,
            ) = emptyList<ArticleView>()
        }
    private val listed =
        object : ListedStockQuery {
            override fun all() = emptyList<ListedStockView>()

            override fun search(
                text: String,
                limit: Int,
            ) = emptyList<ListedStockView>()

            override fun names() = mapOf(samsung to "삼성전자")
        }

    private fun service(target: Int = 2) = ModelCheckUseCase(labels, judgments, news, listed, target, clock)

    private fun add(
        market: Market,
        symbol: Symbol?,
        publishedAt: Instant = now.minusSeconds(3600),
        backfill: Boolean = false,
        model: String = "jev",
        verdict: VerdictView = VerdictView.POSITIVE,
        probability: String = "0.9",
        withheld: Boolean = false,
        judgedAt: Instant = publishedAt.plusSeconds(60),
        articleId: UUID = UUID.randomUUID(),
    ): UUID {
        articles.putIfAbsent(
            articleId,
            ArticleView(
                articleId,
                "제목 $articleId",
                "요약",
                "https://x.example/$articleId",
                SourceTypeView.YONHAP_RSS,
                "연합",
                publishedAt,
                setOfNotNull(symbol),
                market,
                LanguageView.KO,
                backfill,
                TargetPriorityView.WATCHLIST,
            ),
        )
        judgmentList +=
            JudgmentView(
                UUID.randomUUID(),
                articleId,
                symbol,
                market,
                model,
                verdict,
                BigDecimal(probability),
                withheld,
                "이유",
                publishedAt,
                judgedAt,
                false,
                backfill,
                "v1",
            )
        return articleId
    }

    @Test
    fun queueExcludesLabeledPairsAndBackfillOnly() {
        val a = add(Market.KR, samsung)
        val b = add(Market.KR, samsung)
        add(Market.KR, samsung, backfill = true)
        service().label(a, "005930", Market.KR, LabelValueView.POSITIVE, null)
        val queue = service().nextToLabel(null, 10)
        assertEquals(listOf(b), queue.map { it.articleId })
    }

    @Test
    fun sameArticleWithAnotherTargetStaysInQueue() {
        val id = add(Market.KR, samsung)
        add(Market.KR, null, articleId = id)
        service().label(id, "005930", Market.KR, LabelValueView.NEGATIVE, null)
        val q = service().nextToLabel(null, 10)
        assertEquals(1, q.size)
        assertEquals(null, q.single().target.symbol)
        assertEquals("국내 시장 전체", q.single().target.name)
    }

    @Test
    fun queueItemCarriesNoJudgmentFields() {
        add(Market.KR, samsung, verdict = VerdictView.NEGATIVE, probability = "0.77")
        val item = service().nextToLabel(null, 1).single()
        assertEquals("삼성전자", item.target.name)
        val banned = listOf("verdict", "probab", "reason", "withheld", "model", "judg", "confidence", "label")
        val names =
            (LabelQueueItemView::class.java.declaredFields + com.traid.evaluation.query.LabelTargetView::class.java.declaredFields)
                .map {
                    it.name.lowercase()
                }
        banned.forEach { b -> assertFalse(names.any { it.contains(b) }, "queue DTO must not expose '$b': $names") }
        val text = item.toString()
        assertFalse(text.contains("0.77") || text.contains("이유") || text.contains("NEGATIVE"))
    }

    @Test
    fun queueAlternatesMarketsAndPrefersRecentDays() {
        val kr = (1..3).map { add(Market.KR, samsung, publishedAt = now.minusSeconds(3600L * it)) }
        val us = (1..3).map { add(Market.US, nvda, publishedAt = now.minusSeconds(3600L * it)) }
        val old = add(Market.KR, samsung, publishedAt = now.minusSeconds(86400L * 5))
        val q = service().nextToLabel(null, 6)
        assertEquals(listOf(Market.KR, Market.US, Market.KR, Market.US, Market.KR, Market.US), q.map { it.target.market })
        assertEquals((kr + us).toSet(), q.map { it.articleId }.toSet())
        assertFalse(q.any { it.articleId == old })
    }

    @Test
    fun queueOrderIsDeterministicAndNotJustLatestFirst() {
        // 같은 날 안에서 해시 순서이므로, 두 번 불러도 같고 발행 시각 순서와 다를 수 있다.
        val ids = (1..12).map { add(Market.KR, samsung, publishedAt = now.minusSeconds(60L * it)) }
        val first = service().nextToLabel(Market.KR, 12).map { it.articleId }
        assertEquals(first, service().nextToLabel(Market.KR, 12).map { it.articleId })
        assertEquals(ids.toSet(), first.toSet())
        assertTrue(first != ids, "queue should not be plain newest-first")
    }

    @Test
    fun marketFilterApplies() {
        add(Market.KR, samsung)
        val us = add(Market.US, nvda)
        assertEquals(listOf(us), service().nextToLabel(Market.US, 5).map { it.articleId })
    }

    @Test
    fun rejectsLabelWithoutMatchingJudgment() {
        val id = add(Market.KR, samsung)
        assertFailsWith<InvalidLabelException> { service().label(id, "000660", Market.KR, LabelValueView.POSITIVE, null) }
        assertFailsWith<InvalidLabelException> { service().label(UUID.randomUUID(), "005930", Market.KR, LabelValueView.POSITIVE, null) }
        val bf = add(Market.KR, samsung, backfill = true)
        assertFailsWith<InvalidLabelException> { service().label(bf, "005930", Market.KR, LabelValueView.POSITIVE, null) }
    }

    @Test
    fun relabelingKeepsOneRowAndBumpsRevision() {
        val id = add(Market.KR, samsung)
        val s = service()
        s.label(id, "005930", Market.KR, LabelValueView.POSITIVE, null)
        val v = s.label(id, "005930", Market.KR, LabelValueView.NEGATIVE, "고침")
        assertEquals(2, v.revision)
        assertEquals(1, s.recentLabels(10).size)
        assertTrue(s.unlabel(id, "005930", Market.KR))
        assertFalse(s.unlabel(id, "005930", Market.KR))
    }

    @Test
    fun gateIsDoneOnlyWhenBothMarketsReachTarget() {
        val s = service(target = 2)
        repeat(2) { s.label(add(Market.KR, samsung), "005930", Market.KR, LabelValueView.POSITIVE, null) }
        repeat(1) { s.label(add(Market.US, nvda), "NVDA", Market.US, LabelValueView.POSITIVE, null) }
        assertEquals(listOf(2, 1, 2, false), s.status().let { listOf(it.labeledKr, it.labeledUs, it.targetPerMarket, it.done) })
        s.label(add(Market.US, nvda), "NVDA", Market.US, LabelValueView.NEUTRAL, null)
        assertTrue(s.status().done)
    }

    @Test
    fun reportScoresEarliestNonBackfillJudgmentAgainstLabel() {
        val id = add(Market.KR, samsung, verdict = VerdictView.NEGATIVE, probability = "0.8")
        // 나중에 한 다른 답과 소급 판정은 무시한다.
        add(Market.KR, samsung, articleId = id, verdict = VerdictView.POSITIVE, judgedAt = now)
        add(Market.KR, samsung, articleId = id, verdict = VerdictView.POSITIVE, backfill = true, judgedAt = now.minusSeconds(100000))
        val s = service()
        s.label(id, "005930", Market.KR, LabelValueView.NEGATIVE, null)
        val r = s.report()
        assertEquals(1, r.nLabeled)
        val m = r.models.single()
        assertEquals(1.0, m.accuracy)
        assertEquals("v1", m.promptVersion)
    }

    private class MemoryLabels : ArticleLabelRepository {
        val rows = LinkedHashMap<Pair<UUID, LabelTarget>, ArticleLabel>()

        override fun save(label: ArticleLabel) {
            rows[label.articleId to label.target] = label
        }

        override fun find(
            articleId: UUID,
            target: LabelTarget,
        ) = rows[articleId to target]

        override fun delete(
            articleId: UUID,
            target: LabelTarget,
        ) = rows.remove(articleId to target) != null

        override fun recent(limit: Int) = rows.values.sortedByDescending { it.labeledAt }.take(limit)

        override fun all() = rows.values.toList()

        override fun labeledPairs(articleIds: Collection<UUID>) = rows.keys.filterTo(HashSet()) { it.first in articleIds }

        override fun countByMarket() = rows.values.groupingBy { it.target.market }.eachCount()
    }
}
