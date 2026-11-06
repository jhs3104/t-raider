package com.traid.judgment.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.Judgment
import com.traid.judgment.command.domain.JudgmentRepository
import com.traid.judgment.command.domain.JudgmentTarget
import com.traid.judgment.command.domain.Verdict
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import com.traid.support.config.TraidProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.UUID

class JudgeArticlesServiceTest {
    private val now = Instant.parse("2026-11-07T03:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)

    private fun article(
        symbols: Set<String> = emptySet(),
        market: Market? = Market.KR,
        backfill: Boolean = false,
    ) = ArticleView(
        id = UUID.randomUUID(),
        title = "t",
        summary = "s",
        url = "https://example.com/a",
        sourceType = SourceTypeView.NAVER_NEWS,
        publisher = "p",
        publishedAt = now.minusSeconds(3600),
        symbols = symbols.map { Symbol(it) }.toSet(),
        market = market,
        language = LanguageView.KO,
        backfill = backfill,
        targetPriority = TargetPriorityView.WATCHLIST,
    )

    private class FakeArticles(
        val list: List<ArticleView>,
    ) : ArticleQuery {
        var lastSince: Instant? = null
        var lastLimit: Int? = null

        override fun recentCandidates(
            since: Instant,
            limit: Int,
        ): List<ArticleView> {
            lastSince = since
            lastLimit = limit
            return list
        }

        override fun byIds(ids: Collection<UUID>) = list.filter { it.id in ids }

        override fun recent(
            filter: ArticleFilter,
            page: Int,
            size: Int,
        ) = list
    }

    private class FakeRepo : JudgmentRepository {
        val saved = mutableListOf<Judgment>()

        override fun exists(
            articleId: UUID,
            target: JudgmentTarget,
            modelId: String,
            promptVersion: String,
        ) = saved.any {
            it.articleId == articleId && it.target == target && it.modelId == modelId && it.promptVersion == promptVersion
        }

        override fun save(j: Judgment) {
            saved += j
        }

        override fun findByArticleIds(ids: Collection<UUID>) = saved.filter { it.articleId in ids }
    }

    private class FakeStore : CallCounterStore {
        val counts = mutableMapOf<Pair<String, YearMonth>, Int>()

        override fun count(
            modelId: String,
            month: YearMonth,
        ) = counts[modelId to month] ?: 0

        override fun increment(
            modelId: String,
            month: YearMonth,
        ) {
            counts[modelId to month] = count(modelId, month) + 1
        }
    }

    private class FakeModel(
        override val modelId: String,
        override val enabled: Boolean = true,
        var fail: Boolean = false,
    ) : DecisionModel {
        override var promptVersion = "v1"
        val inputs = mutableListOf<JudgmentInput>()

        override fun judge(input: JudgmentInput): ModelAnswer {
            inputs += input
            if (fail) error("boom")
            return ModelAnswer(
                Verdict.POSITIVE,
                mapOf(Verdict.POSITIVE to BigDecimal("0.8"), Verdict.NEUTRAL to BigDecimal("0.2")),
                "r",
            )
        }
    }

    private fun service(
        models: List<DecisionModel>,
        articles: ArticleQuery,
        repo: JudgmentRepository = FakeRepo(),
        limits: Map<String, Int> = emptyMap(),
        store: CallCounterStore = FakeStore(),
    ) = JudgeArticlesService(
        models,
        articles,
        repo,
        CallBudget(limits, store, clock),
        TraidProperties(),
        clock,
    )

    @Test
    fun oneJudgmentPerSymbolOrMarketWide() {
        val two = article(setOf("005930", "000660"))
        val none = article()
        val repo = FakeRepo()
        val model = FakeModel("jev")
        val report = service(listOf(model), FakeArticles(listOf(two, none)), repo).judgePending()
        assertEquals(3, report.saved)
        assertEquals(2, repo.saved.count { it.articleId == two.id })
        assertTrue(repo.saved.any { it.articleId == none.id && it.target == JudgmentTarget.MarketWide(Market.KR) })
        assertTrue(model.inputs.any { it.targetLabel == "국내 시장 전체" })
    }

    @Test
    fun rejudgesOnlyWhenPromptVersionChanges() {
        val a = article(setOf("005930"))
        val repo = FakeRepo()
        val model = FakeModel("jev")
        val svc = service(listOf(model), FakeArticles(listOf(a)), repo)
        assertEquals(1, svc.judgePending().saved)
        assertEquals(0, svc.judgePending().saved)
        model.promptVersion = "v2"
        assertEquals(1, svc.judgePending().saved)
        assertEquals(listOf("v1", "v2"), repo.saved.map { it.promptVersion })
        assertEquals(0, svc.judgePending().saved)
    }

    @Test
    fun usesSinceAndLimitFromProps() {
        val articles = FakeArticles(emptyList())
        service(listOf(FakeModel("jev")), articles).judgePending(batchSize = 10)
        assertEquals(40, articles.lastLimit)
        assertEquals(now.minus(java.time.Duration.ofDays(7)), articles.lastSince)
    }

    @Test
    fun failedModelCallSavesNothingAndRetriesNextCycle() {
        val a = article(setOf("005930"))
        val repo = FakeRepo()
        val model = FakeModel("jev", fail = true)
        val svc = service(listOf(model), FakeArticles(listOf(a)), repo)
        val first = svc.judgePending()
        assertEquals(0, repo.saved.size)
        assertEquals(1, first.failed)
        model.fail = false
        svc.judgePending()
        assertEquals(1, repo.saved.size)
        assertEquals(2, model.inputs.size)
    }

    @Test
    fun skipsAlreadyJudgedTargetForSameModel() {
        val a = article(setOf("005930"))
        val repo = FakeRepo()
        val model = FakeModel("jev")
        val svc = service(listOf(model), FakeArticles(listOf(a)), repo)
        svc.judgePending()
        svc.judgePending()
        assertEquals(1, model.inputs.size)
        assertEquals(1, repo.saved.size)
    }

    @Test
    fun budgetExhaustedSkipsModel() {
        val a = article(setOf("005930"))
        val repo = FakeRepo()
        val blocked = FakeModel("blocked")
        val other = FakeModel("other")
        val report =
            service(listOf(blocked, other), FakeArticles(listOf(a)), repo, limits = mapOf("blocked" to 0)).judgePending()
        assertEquals(0, blocked.inputs.size)
        assertEquals(1, other.inputs.size)
        assertEquals(listOf("blocked"), report.skippedBudget)
        assertEquals(listOf("other"), repo.saved.map { it.modelId })
    }

    @Test
    fun disabledModelIsNotCalled() {
        val a = article(setOf("005930"))
        val off = FakeModel("off", enabled = false)
        val report = service(listOf(off), FakeArticles(listOf(a))).judgePending()
        assertEquals(0, off.inputs.size)
        assertEquals(listOf("off"), report.skippedDisabled)
    }

    @Test
    fun backfillFlagCopiedFromArticle() {
        val a = article(setOf("005930"), backfill = true)
        val repo = FakeRepo()
        service(listOf(FakeModel("jev")), FakeArticles(listOf(a)), repo).judgePending()
        assertTrue(repo.saved.single().backfill)
    }

    @Test
    fun answerMissingChosenVerdictIsFailure() {
        val a = article(setOf("005930"))
        val repo = FakeRepo()
        val bad =
            object : DecisionModel {
                override val modelId = "bad"
                override val promptVersion = "v1"
                override val enabled = true

                override fun judge(input: JudgmentInput) = ModelAnswer(Verdict.NEGATIVE, mapOf(Verdict.POSITIVE to BigDecimal("0.9")), null)
            }
        val report = service(listOf(bad), FakeArticles(listOf(a)), repo).judgePending()
        assertEquals(0, repo.saved.size)
        assertEquals(1, report.failed)
    }

    @Test
    fun batchSizeCapsModelCallsPerModel() {
        val list = (1..5).map { article(setOf("00593$it")) }
        val model = FakeModel("jev")
        service(listOf(model), FakeArticles(list)).judgePending(batchSize = 2)
        assertEquals(2, model.inputs.size)
    }
}
