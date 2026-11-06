package com.traid.judgment.command.application

import com.traid.common.Market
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
import java.util.UUID

data class JudgeReport(
    val saved: Int,
    val failed: Int,
    val skippedBudget: List<String>,
    val skippedDisabled: List<String>,
)

class JudgeArticlesService(
    private val models: List<DecisionModel>,
    private val articles: ArticleQuery,
    private val judgments: JudgmentRepository,
    private val budget: CallBudget,
    private val props: TraidProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun judgePending(batchSize: Int = 50): JudgeReport {
        val now = clock.instant()
        val candidates = articles.recentCandidates(now.minus(props.judgment.lookback), batchSize * CANDIDATE_FACTOR)
        var saved = 0
        var failed = 0
        val skippedBudget = mutableListOf<String>()
        val skippedDisabled = mutableListOf<String>()

        for (model in models) {
            if (!model.enabled) {
                skippedDisabled += model.modelId
                continue
            }
            var calls = 0
            var budgetHit = false
            loop@ for (article in candidates) {
                for (target in targetsOf(article)) {
                    if (calls >= batchSize) break@loop
                    if (judgments.exists(article.id, target, model.modelId, model.promptVersion)) continue
                    if (!budget.tryConsume(model.modelId, now)) {
                        budgetHit = true
                        break@loop
                    }
                    calls++
                    if (judgeOne(model, article, target)) saved++ else failed++
                }
            }
            if (budgetHit) skippedBudget += model.modelId
        }
        return JudgeReport(saved, failed, skippedBudget, skippedDisabled)
    }

    private fun judgeOne(
        model: DecisionModel,
        article: ArticleView,
        target: JudgmentTarget,
    ): Boolean =
        try {
            val answer =
                model.judge(
                    JudgmentInput(
                        title = article.title,
                        summary = article.summary,
                        publisher = article.publisher,
                        publishedAt = article.publishedAt,
                        targetLabel = labelOf(target),
                        language = if (article.language == LanguageView.EN) InputLanguage.EN else InputLanguage.KO,
                    ),
                )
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
            true
        } catch (e: Exception) {
            // 저장하지 않았으므로 다음 실행에서 다시 시도한다. 기사 내용과 비밀값은 남기지 않는다.
            log.warn("judgment failed model={} article={} cause={}", model.modelId, article.id, e.javaClass.simpleName)
            false
        }

    private fun targetsOf(article: ArticleView): List<JudgmentTarget> =
        if (article.symbols.isEmpty()) {
            listOf(JudgmentTarget.MarketWide(article.market ?: Market.KR))
        } else {
            article.symbols.map { JudgmentTarget.Stock(it, article.market ?: marketOf(it.value)) }
        }

    private fun marketOf(symbol: String): Market = if (symbol.length == 6 && symbol.all { it.isDigit() }) Market.KR else Market.US

    private fun labelOf(target: JudgmentTarget): String =
        when (target) {
            is JudgmentTarget.Stock -> target.symbol.value
            is JudgmentTarget.MarketWide -> if (target.market == Market.KR) "국내 시장 전체" else "미국 시장 전체"
        }

    private companion object {
        const val CANDIDATE_FACTOR = 4
    }
}
