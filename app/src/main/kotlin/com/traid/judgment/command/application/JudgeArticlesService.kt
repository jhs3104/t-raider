package com.traid.judgment.command.application

import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.Judgment
import com.traid.judgment.command.domain.JudgmentRepository
import com.traid.judgment.command.domain.JudgmentTarget
import com.traid.judgment.command.domain.LatePolicy
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.LanguageView
import com.traid.support.config.TraidProperties
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.util.UUID

data class JudgeReport(
    val saved: Int,
    val failed: Int,
    val skippedBudget: List<String>,
    val skippedDisabled: List<String>,
    /** 연속 실패가 MAX_CONSECUTIVE_FAILURES번 나서 이번 실행에서 멈춘 모델. 다음 실행에서 다시 시도한다. */
    val stoppedAfterFailures: List<String> = emptyList(),
)

class JudgeArticlesService(
    private val models: List<DecisionModel>,
    private val articles: ArticleQuery,
    private val judgments: JudgmentRepository,
    private val budget: CallBudget,
    private val account: AccountQuery,
    private val props: TraidProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private enum class Outcome { SAVED, FAILED }

    fun judgePending(batchSize: Int = 50): JudgeReport {
        val now = clock.instant()
        // 설계 8절: 판정 처리량이 모자라면 보유 → 관심 → 지수 구성 종목 → 시장 키워드 순서, 같은 순위면 최신 기사부터.
        val candidates =
            articles
                .recentCandidates(now.minus(props.judgment.lookback), batchSize * CANDIDATE_FACTOR)
                .sortedWith(compareBy<ArticleView> { it.targetPriority.ordinal }.thenByDescending { it.publishedAt })
        val names = if (candidates.isEmpty()) emptyMap() else instrumentNames()
        var saved = 0
        var failed = 0
        val skippedBudget = mutableListOf<String>()
        val skippedDisabled = mutableListOf<String>()
        val stopped = mutableListOf<String>()

        for (model in models) {
            if (!model.enabled) {
                skippedDisabled += model.modelId
                continue
            }
            var calls = 0
            var streak = 0
            var budgetHit = false
            loop@ for (article in candidates) {
                for (target in targetsOf(article)) {
                    if (calls >= batchSize) break@loop
                    if (judgments.exists(article.id, target, model.modelId, model.promptVersion)) continue
                    if (!budget.hasRemaining(model.modelId, now)) {
                        budgetHit = true
                        break@loop
                    }
                    calls++
                    if (judgeOne(model, article, target, names, now) == Outcome.SAVED) {
                        saved++
                        streak = 0
                    } else {
                        failed++
                        streak++
                    }
                    if (streak >= MAX_CONSECUTIVE_FAILURES) {
                        log.warn("Model {} failed {} times in a row; skipping it for this run", model.modelId, streak)
                        stopped += model.modelId
                        break@loop
                    }
                }
            }
            if (budgetHit) skippedBudget += model.modelId
        }
        return JudgeReport(saved, failed, skippedBudget, skippedDisabled, stopped)
    }

    private fun judgeOne(
        model: DecisionModel,
        article: ArticleView,
        target: JudgmentTarget,
        names: Map<Symbol, String>,
        now: Instant,
    ): Outcome {
        val input =
            JudgmentInput(
                title = article.title,
                summary = article.summary,
                publisher = article.publisher,
                publishedAt = article.publishedAt,
                targetLabel = labelOf(target, names),
                language = if (article.language == LanguageView.EN) InputLanguage.EN else InputLanguage.KO,
            )
        val answer =
            try {
                model.judge(input)
            } catch (e: ModelUnreachableException) {
                // 응답을 받지 못했으므로 호출 예산을 쓰지 않는다. 다음 실행에서 다시 시도한다.
                log.warn("judgment failed model={} article={} cause=unreachable", model.modelId, article.id)
                return Outcome.FAILED
            } catch (e: Exception) {
                // 응답(오류 응답 포함)을 받은 호출은 비용이므로 센다. 기사 내용과 비밀값은 남기지 않는다.
                budget.record(model.modelId, now)
                log.warn("judgment failed model={} article={} cause={}", model.modelId, article.id, e.javaClass.simpleName)
                return Outcome.FAILED
            }
        budget.record(model.modelId, now)
        return try {
            val probability =
                requireNotNull(answer.probabilities[answer.verdict]) { "answer lacks probability for chosen verdict" }
            val judgedAt = clock.instant()
            judgments.save(
                Judgment(
                    id = UUID.randomUUID(),
                    articleId = article.id,
                    target = target,
                    modelId = model.modelId,
                    promptVersion = model.promptVersion,
                    verdict = answer.verdict,
                    probability = probability,
                    probabilities = answer.probabilities,
                    reason = answer.reason,
                    publishedAt = article.publishedAt,
                    judgedAt = judgedAt,
                    late = LatePolicy.isLate(article.publishedAt, judgedAt, props.judgment.lateAfter),
                    backfill = article.backfill,
                ),
            )
            Outcome.SAVED
        } catch (e: Exception) {
            // 저장하지 않았으므로 다음 실행에서 다시 시도한다.
            log.warn("judgment failed model={} article={} cause={}", model.modelId, article.id, e.javaClass.simpleName)
            Outcome.FAILED
        }
    }

    private fun targetsOf(article: ArticleView): List<JudgmentTarget> =
        if (article.symbols.isEmpty()) {
            listOf(JudgmentTarget.MarketWide(article.market ?: Market.KR))
        } else {
            article.symbols.map { JudgmentTarget.Stock(it, article.market ?: marketOf(it.value)) }
        }

    private fun marketOf(symbol: String): Market = if (symbol.length == 6 && symbol.all { it.isDigit() }) Market.KR else Market.US

    /** 종목 이름: 지수 구성 종목 < 관심 < 보유 순으로 덮어쓴다. 계좌 조회가 실패하면 코드만 쓴다. */
    private fun instrumentNames(): Map<Symbol, String> =
        try {
            val names = linkedMapOf<Symbol, String>()
            account.universe().forEach { names[it.symbol] = it.name }
            account.watchlist().forEach { names[it.symbol] = it.name }
            account.holdings().forEach { names[it.symbol] = it.name }
            names
        } catch (e: Exception) {
            log.warn("instrument names unavailable; labelling targets by code: {}", e.javaClass.simpleName)
            emptyMap()
        }

    private fun labelOf(
        target: JudgmentTarget,
        names: Map<Symbol, String>,
    ): String =
        when (target) {
            is JudgmentTarget.Stock -> {
                val code = target.symbol.value
                val name = names[target.symbol]?.trim()
                if (name.isNullOrEmpty() || name == code) code else "$name($code)"
            }
            is JudgmentTarget.MarketWide -> if (target.market == Market.KR) "국내 시장 전체" else "미국 시장 전체"
        }

    private companion object {
        const val CANDIDATE_FACTOR = 4
        const val MAX_CONSECUTIVE_FAILURES = 3
    }
}
