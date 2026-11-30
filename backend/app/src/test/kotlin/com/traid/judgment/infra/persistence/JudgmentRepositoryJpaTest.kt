package com.traid.judgment.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.application.CallCounterStore
import com.traid.judgment.command.domain.entity.Judgment
import com.traid.judgment.command.domain.repository.JudgmentRepository
import com.traid.judgment.command.domain.vo.JudgmentTarget
import com.traid.judgment.command.domain.vo.Verdict
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.VerdictView
import com.traid.news.command.domain.entity.Article
import com.traid.news.command.domain.repository.ArticleRepository
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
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

    private fun exists(
        article: UUID,
        target: JudgmentTarget,
        modelId: String,
        promptVersion: String,
    ) = (article to target) in repo.judgedPairs(listOf(article), modelId, promptVersion)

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
    ) = undecided(articleId, target, modelId, probability, judgedAt, promptVersion)
        .copy(threshold = BigDecimal("0.6"), withheld = BigDecimal(probability) < BigDecimal("0.6"))

    private fun undecided(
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
        assertFalse(exists(a, stock, "fake", "v1"))
        assertFalse(exists(a, wide, "fake", "v1"))
        repo.save(judgment(a, stock))
        repo.save(judgment(a, wide))
        assertTrue(exists(a, stock, "fake", "v1"))
        assertTrue(exists(a, wide, "fake", "v1"))
        assertFalse(exists(a, stock, "other", "v1"))
        assertFalse(exists(a, JudgmentTarget.Stock(Symbol("000660"), Market.KR), "fake", "v1"))
        assertFalse(exists(a, JudgmentTarget.MarketWide(Market.US), "fake", "v1"))
    }

    @Test
    fun samePromptVersionIsIdentityDifferentVersionIsNewRecord() {
        val a = newArticle()
        val stock = JudgmentTarget.Stock(Symbol("005930"), Market.KR)
        repo.save(judgment(a, stock, promptVersion = "v1"))
        repo.save(judgment(a, stock, promptVersion = "v2"))
        assertTrue(exists(a, stock, "fake", "v1"))
        assertTrue(exists(a, stock, "fake", "v2"))
        assertFalse(exists(a, stock, "fake", "v3"))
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

    @Test
    fun theThresholdAndWithheldDecidedAtJudgmentTimeAreStoredAndWinOverTheCurrentPolicy() {
        val a = newArticle()
        val stock = JudgmentTarget.Stock(Symbol("005930"), Market.KR)
        // 판정할 때 기준값 0.7을 적용해서 0.65는 판단 보류로 저장했다.
        val j = judgment(a, stock, modelId = "fake", probability = "0.65").copy(threshold = BigDecimal("0.7"), withheld = true)
        repo.save(j)
        val view = query.forArticles(listOf(a)).getValue(a).single()
        assertTrue(view.withheld) // 지금 정책(기본 0.6)이라면 보류가 아니지만 저장된 값을 따른다
        assertEquals(1, query.byIds(listOf(j.id)).size)
        // 옛 행(저장된 값 없음)은 지금 정책으로 계산한다: 평가는 바뀌지 않는다.
        val oldArticle = newArticle()
        val oldId = UUID.randomUUID()
        jdbc.update(
            """insert into judgment (id, article_id, target_symbol, target_market, model_id, prompt_version, verdict, probability,
                   published_at, judged_at, late, backfill) values (?, ?, '005930', 'KR', 'fake', 'v1', 'POSITIVE', 0.65, now(), now(), false, false)""",
            oldId,
            oldArticle,
        )
        assertFalse(query.byIds(listOf(oldId)).single().withheld)
        // 새로 저장하는 판정은 결정이 있어야 한다(옛 null 행은 읽기만 된다).
        assertFailsWith<Exception> { repo.save(undecided(newArticle(), stock, probability = "0.65")) }
    }

    @Autowired lateinit var jpa: com.traid.judgment.infra.persistence.JudgmentJpaRepository

    @Autowired lateinit var txManager: org.springframework.transaction.PlatformTransactionManager

    @Autowired lateinit var jdbc: org.springframework.jdbc.core.JdbcTemplate

    @Test
    fun aSavedJudgmentIsInsertOnlySoSavingTheSameIdAgainFailsAndNothingIsRewritten() {
        val a = newArticle()
        val j = judgment(a, JudgmentTarget.MarketWide(Market.KR)).copy(threshold = BigDecimal("0.6"), withheld = false)
        repo.save(j)
        assertFailsWith<Exception> { repo.save(j.copy(verdict = Verdict.NEGATIVE, threshold = BigDecimal("0.9"), withheld = true)) }
        // 불러온 엔티티를 바꿔도 UPDATE가 나가지 않는다.
        org.springframework.transaction.support
            .TransactionTemplate(txManager)
            .execute {
                val e = jpa.findById(j.id).get()
                e.threshold = BigDecimal("0.99")
                e.withheld = true
                e.verdict = "NEGATIVE"
                jpa.flush()
            }
        val row = jdbc.queryForMap("select verdict, threshold, withheld from judgment where id = ?", j.id)
        assertEquals("POSITIVE", row["verdict"])
        assertEquals(0, BigDecimal("0.6").compareTo(row["threshold"] as BigDecimal))
        assertEquals(false, row["withheld"])
    }

    @Test
    fun theDatabaseRejectsAThresholdWithoutAWithheldFlag() {
        val a = newArticle()
        assertFailsWith<Exception> {
            jdbc.update(
                """insert into judgment (id, article_id, target_symbol, target_market, model_id, prompt_version, verdict, probability,
                   published_at, judged_at, late, backfill, threshold) values (?, ?, '', 'KR', 'fake', 'v9', 'POSITIVE', 0.9, now(), now(), false, false, 0.6)""",
                UUID.randomUUID(),
                a,
            )
        }
    }
}
