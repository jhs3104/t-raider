package com.traid.judgment.command.application

import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.entity.Judgment
import com.traid.judgment.command.domain.repository.JudgmentRepository
import com.traid.judgment.command.domain.service.LatePolicyService
import com.traid.judgment.command.domain.vo.JudgmentTarget
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.query.JudgmentSaved
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.namesWithAccount
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.LanguageView
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

data class JudgeReport(
    val saved: Int,
    val failed: Int,
    val skippedBudget: List<String>,
    val skippedDisabled: List<String>,
    val stoppedAfterFailures: List<String> = emptyList(),
    /** 로컬 LLM이 밀려서 미룬 모델(ADR-0021 12절). 다음 실행에서 다시 한다. */
    val deferredBacklog: List<String> = emptyList(),
)

/** ADR-0021 8절. 알림이 실패해도 판정은 이미 저장됐다. 받는 쪽은 1분마다 도는 조회로 다시 확인한다. */
fun interface JudgmentSavedPublisher {
    fun publish(event: JudgmentSaved)

    companion object {
        val NONE = JudgmentSavedPublisher { }
    }
}

class JudgeArticlesUseCase(
    private val models: List<DecisionModel>,
    private val articles: ArticleQuery,
    private val judgments: JudgmentRepository,
    private val budget: CallBudget,
    private val account: AccountQuery,
    private val listed: ListedStockQuery,
    private val lookback: Duration,
    private val lateAfter: Duration,
    private val clock: Clock,
    /** 판정마다 적용한 기준값과 판단 보류 여부를 함께 저장한다. */
    private val thresholds: ThresholdPolicy,
    private val saved: JudgmentSavedPublisher = JudgmentSavedPublisher.NONE,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private enum class Outcome { SAVED, FAILED }

    fun judgePending(
        batchSize: Int = 50,
        defer: (String) -> Boolean = { false },
    ): JudgeReport {
        val now = clock.instant()
        // 설계 8절: 처리량이 모자라면 보유 → 관심 → 지수 구성 종목 → 시장 키워드 순서, 같은 순위면 최신 기사부터.
        val candidates =
            articles
                .recentCandidates(now.minus(lookback), batchSize * CANDIDATE_FACTOR)
                .sortedWith(compareBy<ArticleView> { it.targetPriority.ordinal }.thenByDescending { it.publishedAt })
        val names = if (candidates.isEmpty()) emptyMap() else instrumentNames()
        var saved = 0
        var failed = 0
        val skippedBudget = mutableListOf<String>()
        val skippedDisabled = mutableListOf<String>()
        val stopped = mutableListOf<String>()
        val deferred = mutableListOf<String>()

        for (model in models) {
            if (!model.enabled) {
                skippedDisabled += model.modelId
                continue
            }
            if (defer(model.modelId)) {
                deferred += model.modelId
                continue
            }
            val judged = judgments.judgedPairs(candidates.map { it.id }, model.modelId, model.promptVersion)
            var calls = 0
            var streak = 0
            var budgetHit = false
            loop@ for (article in candidates) {
                for (target in targetsOf(article)) {
                    if (calls >= batchSize) break@loop
                    if ((article.id to target) in judged) continue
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
        return JudgeReport(saved, failed, skippedBudget, skippedDisabled, stopped, deferred)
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
                // 응답을 받지 못했으므로 호출 예산을 쓰지 않는다.
                log.warn("judgment failed model={} article={} cause=unreachable", model.modelId, article.id)
                return Outcome.FAILED
            } catch (e: Exception) {
                // 응답(오류 응답 포함)을 받은 호출은 비용이므로 센다. 기사 내용과 비밀값은 로그에 남기지 않는다.
                budget.record(model.modelId, now)
                log.warn("judgment failed model={} article={} cause={}", model.modelId, article.id, e.javaClass.simpleName)
                return Outcome.FAILED
            }
        budget.record(model.modelId, now)
        return try {
            val probability =
                requireNotNull(answer.probabilities[answer.verdict]) { "answer lacks probability for chosen verdict" }
            val judgedAt = clock.instant()
            val judgment =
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
                    late = LatePolicyService.isLate(article.publishedAt, judgedAt, lateAfter),
                    backfill = article.backfill,
                ).decidedWith(thresholds)
            judgments.save(judgment)
            notifySaved(judgment, target)
            Outcome.SAVED
        } catch (e: Exception) {
            log.warn("judgment failed model={} article={} cause={}", model.modelId, article.id, e.javaClass.simpleName)
            Outcome.FAILED
        }
    }

    private fun notifySaved(
        judgment: Judgment,
        target: JudgmentTarget,
    ) {
        try {
            saved.publish(
                JudgmentSaved(
                    judgmentId = judgment.id,
                    articleId = judgment.articleId,
                    symbol = (target as? JudgmentTarget.Stock)?.symbol,
                    market = if (target is JudgmentTarget.Stock) target.market else (target as JudgmentTarget.MarketWide).market,
                    modelId = judgment.modelId,
                ),
            )
        } catch (e: Exception) {
            // 판정은 저장됐다. 받는 쪽은 주기 조회로 다시 찾는다.
            log.warn("judgment saved notification failed: {}", e.javaClass.simpleName)
        }
    }

    private fun targetsOf(article: ArticleView): List<JudgmentTarget> =
        if (article.symbols.isEmpty()) {
            listOf(JudgmentTarget.MarketWide(article.market ?: Market.KR))
        } else {
            article.symbols.map { JudgmentTarget.Stock(it, article.market ?: Market.inferFrom(it.value)) }
        }

    private fun instrumentNames(): Map<Symbol, String> {
        val fromAccount =
            try {
                account.instrumentNames()
            } catch (e: Exception) {
                log.warn("account names unavailable: {}", e.javaClass.simpleName)
                emptyMap()
            }
        return try {
            listed.namesWithAccount(fromAccount)
        } catch (e: Exception) {
            log.warn("listed stock names unavailable; labelling by account names or code: {}", e.javaClass.simpleName)
            fromAccount
        }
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
