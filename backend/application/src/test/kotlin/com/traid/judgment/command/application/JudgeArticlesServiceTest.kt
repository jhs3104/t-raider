package com.traid.judgment.command.application

import com.traid.account.query.AccountQuery
import com.traid.account.query.HoldingView
import com.traid.account.query.WatchlistView
import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.entity.Judgment
import com.traid.judgment.command.domain.repository.JudgmentRepository
import com.traid.judgment.command.domain.vo.JudgmentTarget
import com.traid.judgment.command.domain.vo.Verdict
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.ListedStockView
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.LanguageView
import com.traid.news.query.SourceTypeView
import com.traid.news.query.TargetPriorityView
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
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
        priority: TargetPriorityView = TargetPriorityView.WATCHLIST,
        publishedAt: Instant = now.minusSeconds(3600),
        title: String = "t",
    ) = ArticleView(
        id = UUID.randomUUID(),
        title = title,
        summary = "s",
        url = "https://example.com/a",
        sourceType = SourceTypeView.NAVER_NEWS,
        publisher = "p",
        publishedAt = publishedAt,
        symbols = symbols.map { Symbol(it) }.toSet(),
        market = market,
        language = LanguageView.KO,
        backfill = backfill,
        targetPriority = priority,
    )

    private class FakeListed(
        val stocks: List<ListedStockView> = emptyList(),
    ) : ListedStockQuery {
        var namesCalls = 0

        override fun all() = stocks

        override fun names(): Map<Symbol, String> {
            namesCalls++
            return super.names()
        }

        override fun search(
            text: String,
            limit: Int,
        ) = emptyList<ListedStockView>()
    }

    private class FakeAccount(
        val indexMembers: List<Instrument> = emptyList(),
        val watchlist: List<WatchlistView> = emptyList(),
        val holdings: List<HoldingView> = emptyList(),
    ) : AccountQuery {
        override fun holdings() = holdings

        override fun watchlist() = watchlist

        override fun indexMembers() = indexMembers

        override fun ownedSymbols() = holdings.map { it.symbol }.toSet()
    }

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

        override fun judgedPairs(
            articleIds: Collection<UUID>,
            modelId: String,
            promptVersion: String,
        ) = saved
            .filter { it.articleId in articleIds && it.modelId == modelId && it.promptVersion == promptVersion }
            .mapTo(HashSet()) { it.articleId to it.target }

        override fun save(j: Judgment) {
            saved += j
        }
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
        var unreachable: Boolean = false,
    ) : DecisionModel {
        override var promptVersion = "v1"
        val inputs = mutableListOf<JudgmentInput>()

        override fun judge(input: JudgmentInput): ModelAnswer {
            inputs += input
            if (unreachable) throw ModelUnreachableException("$modelId unreachable: ConnectException")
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
        account: AccountQuery = FakeAccount(),
        listed: ListedStockQuery = FakeListed(),
        thresholds: com.traid.judgment.command.domain.vo.ThresholdPolicy =
            com.traid.judgment.command.domain.vo.ThresholdPolicy(
                BigDecimal("0.6"),
            ),
    ) = JudgeArticlesService(
        models,
        articles,
        repo,
        CallBudget(limits, store),
        account,
        listed,
        Duration.ofDays(7),
        Duration.ofHours(6),
        clock,
        thresholds,
    )

    @Test
    fun theAppliedThresholdAndTheWithheldDecisionAreStoredWithEveryJudgment() {
        val repo = FakeRepo()
        val policy =
            com.traid.judgment.command.domain.vo
                .ThresholdPolicy(BigDecimal("0.6"), mapOf("jev" to BigDecimal("0.85")))
        service(listOf(FakeModel("jev")), FakeArticles(listOf(article(setOf("005930")))), repo, thresholds = policy).judgePending()
        val saved = repo.saved.single()
        assertEquals(0, BigDecimal("0.85").compareTo(saved.threshold)) // 모델별 기준값
        assertEquals(true, saved.withheld) // 0.8 < 0.85
        // 기본 기준값이면 보류가 아니다
        val repo2 = FakeRepo()
        service(listOf(FakeModel("jev")), FakeArticles(listOf(article(setOf("005930")))), repo2).judgePending()
        assertEquals(false, repo2.saved.single().withheld)
        assertEquals(0, BigDecimal("0.6").compareTo(repo2.saved.single().threshold))
    }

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
        assertEquals(now.minus(Duration.ofDays(7)), articles.lastSince)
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

    @Test
    fun connectionRefusedDoesNotConsumeBudget() {
        val a = article(setOf("005930"))
        val store = FakeStore()
        val model = FakeModel("kev", unreachable = true)
        val report = service(listOf(model), FakeArticles(listOf(a)), store = store, limits = mapOf("kev" to 10)).judgePending()
        assertEquals(1, model.inputs.size)
        assertEquals(1, report.failed)
        assertEquals(0, store.count("kev", YearMonth.of(2026, 11)))
    }

    @Test
    fun answeredCallsCountAgainstBudgetEvenWhenTheyFail() {
        val store = FakeStore()
        val ok = FakeModel("jev")
        val bad = FakeModel("bad", fail = true)
        val list = listOf(article(setOf("005930")), article(setOf("000660")))
        service(listOf(ok, bad), FakeArticles(list), store = store, limits = mapOf("jev" to 10, "bad" to 10)).judgePending()
        assertEquals(2, store.count("jev", YearMonth.of(2026, 11)))
        assertEquals(2, store.count("bad", YearMonth.of(2026, 11)))
    }

    @Test
    fun breakerStopsModelAfterThreeConsecutiveFailures() {
        val list = (1..6).map { article(setOf("00593$it")) }
        val down = FakeModel("kev", unreachable = true)
        val up = FakeModel("jev")
        val report = service(listOf(down, up), FakeArticles(list)).judgePending()
        assertEquals(3, down.inputs.size)
        assertEquals(6, up.inputs.size)
        assertEquals(listOf("kev"), report.stoppedAfterFailures)
        assertEquals(3, report.failed)
        assertEquals(6, report.saved)
    }

    @Test
    fun successResetsTheFailureStreak() {
        val list = (1..6).map { article(setOf("00593$it")) }
        var call = 0
        val flaky =
            object : DecisionModel {
                override val modelId = "flaky"
                override val promptVersion = "v1"
                override val enabled = true

                override fun judge(input: JudgmentInput): ModelAnswer {
                    call++
                    if (call % 3 != 0) error("boom")
                    return ModelAnswer(Verdict.NEUTRAL, mapOf(Verdict.NEUTRAL to BigDecimal("0.7")), null)
                }
            }
        val report = service(listOf(flaky), FakeArticles(list)).judgePending()
        assertEquals(6, call)
        assertTrue(report.stoppedAfterFailures.isEmpty())
    }

    @Test
    fun stockLabelUsesKnownNameElseCode() {
        val a = article(setOf("005930", "000660", "NVDA"), market = null)
        val account =
            FakeAccount(
                indexMembers = listOf(Instrument(Symbol("005930"), Market.KR, "삼성전자")),
                watchlist = listOf(WatchlistView(Symbol("NVDA"), Market.US, "NVIDIA", now)),
            )
        val model = FakeModel("jev")
        service(listOf(model), FakeArticles(listOf(a)), account = account).judgePending()
        assertEquals(setOf("삼성전자(005930)", "000660", "NVIDIA(NVDA)"), model.inputs.map { it.targetLabel }.toSet())
    }

    @Test
    fun stockLabelFallsBackToListedNameAndAccountNameWins() {
        val a = article(setOf("000660", "005930", "000001"), market = null)
        val account = FakeAccount(watchlist = listOf(WatchlistView(Symbol("005930"), Market.KR, "삼성", now)))
        val listed =
            FakeListed(
                listOf(
                    ListedStockView(Symbol("000660"), "SK하이닉스", Market.KR),
                    ListedStockView(Symbol("005930"), "삼성전자", Market.KR),
                ),
            )
        val model = FakeModel("jev")
        service(listOf(model), FakeArticles(listOf(a)), account = account, listed = listed).judgePending()
        assertEquals(setOf("SK하이닉스(000660)", "삼성(005930)", "000001"), model.inputs.map { it.targetLabel }.toSet())
        assertEquals(1, listed.namesCalls)
    }

    @Test
    fun candidatesAreJudgedByTargetPriorityThenNewestFirst() {
        val keyword = article(priority = TargetPriorityView.MARKET_KEYWORD, publishedAt = now.minusSeconds(60), title = "keyword")
        val indexOld =
            article(setOf("000001"), priority = TargetPriorityView.INDEX_MEMBER, publishedAt = now.minusSeconds(900), title = "index-old")
        val indexNew =
            article(setOf("000002"), priority = TargetPriorityView.INDEX_MEMBER, publishedAt = now.minusSeconds(300), title = "index-new")
        val holding =
            article(setOf("000003"), priority = TargetPriorityView.HOLDING, publishedAt = now.minusSeconds(3000), title = "holding")
        val watch = article(setOf("000004"), priority = TargetPriorityView.WATCHLIST, publishedAt = now.minusSeconds(1200), title = "watch")
        val model = FakeModel("jev")
        service(listOf(model), FakeArticles(listOf(keyword, indexOld, indexNew, holding, watch))).judgePending()
        assertEquals(listOf("holding", "watch", "index-new", "index-old", "keyword"), model.inputs.map { it.title })
    }
}
