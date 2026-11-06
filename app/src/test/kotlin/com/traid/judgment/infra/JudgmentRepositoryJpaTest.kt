package com.traid.judgment.infra

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.application.CallCounterStore
import com.traid.judgment.command.domain.Judgment
import com.traid.judgment.command.domain.JudgmentRepository
import com.traid.judgment.command.domain.JudgmentTarget
import com.traid.judgment.command.domain.Verdict
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.VerdictView
import com.traid.news.command.domain.Article
import com.traid.news.command.domain.ArticleKind
import com.traid.news.command.domain.ArticleRepository
import com.traid.news.command.domain.ExternalKey
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.SourceType
import com.traid.news.command.domain.TargetPriority
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JudgmentRepositoryJpaTest : DbTest() {
    @Autowired lateinit var repo: JudgmentRepository

    @Autowired lateinit var articles: ArticleRepository

    @Autowired lateinit var query: JudgmentQuery

    @Autowired lateinit var counters: CallCounterStore

    private val t0 = Instant.parse("2026-11-07T00:00:00Z")

    private fun newArticle(): UUID {
        val id = UUID.randomUUID()
        articles.save(
            Article(
                id = id,
                sourceType = SourceType.NAVER_NEWS,
                externalKey = ExternalKey("https://x.example/$id"),
                kind = ArticleKind.NEWS,
                title = "t",
                summary = "s",
                url = "https://x.example/$id",
                publisher = null,
                publishedAt = t0,
                collectedAt = t0,
                symbols = emptySet(),
                market = Market.KR,
                language = Language.KO,
                backfill = false,
                targetPriority = TargetPriority.WATCHLIST,
            ),
        )
        return id
    }

    private fun judgment(
        articleId: UUID,
        target: JudgmentTarget,
        modelId: String = "fake",
        probability: String = "0.8",
        judgedAt: Instant = t0.plusSeconds(60),
        promptVersion: String = "v1",
    ) = Judgment(
        id = UUID.randomUUID(),
        articleId = articleId,
        target = target,
        modelId = modelId,
        promptVersion = promptVersion,
        verdict = Verdict.POSITIVE,
        probability = BigDecimal(probability),
        probabilities =
            mapOf(
                Verdict.POSITIVE to BigDecimal(probability),
                Verdict.NEGATIVE to BigDecimal("0.1"),
                Verdict.NEUTRAL to BigDecimal("0.1"),
            ),
        reason = "이유",
        publishedAt = t0,
        judgedAt = judgedAt,
        late = false,
        backfill = false,
    )

    @Test
    fun existsByArticleTargetModel() {
        val a = newArticle()
        val stock = JudgmentTarget.Stock(Symbol("005930"), Market.KR)
        val wide = JudgmentTarget.MarketWide(Market.KR)
        assertFalse(repo.exists(a, stock, "fake", "v1"))
        assertFalse(repo.exists(a, wide, "fake", "v1"))
        repo.save(judgment(a, stock))
        repo.save(judgment(a, wide))
        assertTrue(repo.exists(a, stock, "fake", "v1"))
        assertTrue(repo.exists(a, wide, "fake", "v1"))
        assertFalse(repo.exists(a, stock, "other", "v1"))
        assertFalse(repo.exists(a, JudgmentTarget.Stock(Symbol("000660"), Market.KR), "fake", "v1"))
        assertFalse(repo.exists(a, JudgmentTarget.MarketWide(Market.US), "fake", "v1"))
    }

    @Test
    fun samePromptVersionIsIdentityDifferentVersionIsNewRecord() {
        val a = newArticle()
        val stock = JudgmentTarget.Stock(Symbol("005930"), Market.KR)
        repo.save(judgment(a, stock, promptVersion = "v1"))
        repo.save(judgment(a, stock, promptVersion = "v2"))
        assertTrue(repo.exists(a, stock, "fake", "v1"))
        assertTrue(repo.exists(a, stock, "fake", "v2"))
        assertFalse(repo.exists(a, stock, "fake", "v3"))
        assertEquals(2, repo.findByArticleIds(listOf(a)).size)
        assertFailsWith<Exception> { repo.save(judgment(a, stock, promptVersion = "v2")) }
    }

    @Test
    fun marketWideDuplicateIsRejectedByUniqueConstraint() {
        val a = newArticle()
        val wide = JudgmentTarget.MarketWide(Market.KR)
        repo.save(judgment(a, wide))
        assertFailsWith<Exception> { repo.save(judgment(a, wide)) }
    }

    @Test
    fun roundTripsAndQueryComputesWithheldPerModel() {
        val a = newArticle()
        val wide = JudgmentTarget.MarketWide(Market.US)
        val stock = JudgmentTarget.Stock(Symbol("NVDA"), Market.US)
        val high = judgment(a, wide, probability = "0.9")
        val low = judgment(a, stock, probability = "0.5")
        repo.save(high)
        repo.save(low)

        val domain = repo.findByArticleIds(listOf(a)).associateBy { it.id }
        assertEquals(wide, domain.getValue(high.id).target)
        assertEquals(stock, domain.getValue(low.id).target)
        assertEquals(0, BigDecimal("0.1").compareTo(domain.getValue(low.id).probabilities[Verdict.NEUTRAL]))

        val views = query.forArticles(listOf(a)).getValue(a).associateBy { it.id }
        assertNull(views.getValue(high.id).targetSymbol)
        assertEquals(Market.US, views.getValue(high.id).targetMarket)
        assertEquals(Symbol("NVDA"), views.getValue(low.id).targetSymbol)
        assertEquals(VerdictView.POSITIVE, views.getValue(low.id).verdict)
        assertFalse(views.getValue(high.id).withheld)
        assertTrue(views.getValue(low.id).withheld)
        assertTrue(query.forArticles(emptyList()).isEmpty())
    }

    @Test
    fun allReturnsJudgmentsJudgedInRange() {
        val a = newArticle()
        val at = Instant.parse("2037-01-01T00:00:00Z")
        val inside = judgment(a, JudgmentTarget.MarketWide(Market.KR), judgedAt = at.plusSeconds(5))
        repo.save(inside)
        repo.save(judgment(newArticle(), JudgmentTarget.MarketWide(Market.KR), judgedAt = at.plusSeconds(500)))
        assertEquals(listOf(inside.id), query.all(at, at.plusSeconds(100)).map { it.id })
        assertEquals("jev", query.primaryModelId())
    }

    @Test
    fun callCounterIncrementsPerModelAndMonth() {
        val model = "m-" + UUID.randomUUID()
        val nov = YearMonth.of(2026, 11)
        assertEquals(0, counters.count(model, nov))
        counters.increment(model, nov)
        counters.increment(model, nov)
        counters.increment(model, nov.plusMonths(1))
        assertEquals(2, counters.count(model, nov))
        assertEquals(1, counters.count(model, nov.plusMonths(1)))
    }

    @Test
    fun callCounterSurvivesConcurrentFirstIncrements() {
        val model = "c-" + UUID.randomUUID()
        val month = YearMonth.of(2026, 12)
        val pool =
            java.util.concurrent.Executors
                .newFixedThreadPool(8)
        try {
            (1..40).map { pool.submit { counters.increment(model, month) } }.forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        assertEquals(40, counters.count(model, month))
    }

    @Test
    fun modelUsageCountsThisMonthPerRegisteredModel() {
        val thisMonth = YearMonth.now(java.time.ZoneId.of("Asia/Seoul"))
        val before = query.modelUsage().single { it.modelId == "jev" }
        counters.increment("jev", thisMonth)
        val after = query.modelUsage().single { it.modelId == "jev" }
        assertEquals(before.callsThisMonth + 1, after.callsThisMonth)
        assertEquals(50000, after.limit)
        assertFalse(after.enabled)
    }
}
