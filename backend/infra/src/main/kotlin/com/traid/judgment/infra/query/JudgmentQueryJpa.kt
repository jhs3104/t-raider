package com.traid.judgment.infra.query

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.judgment.command.application.CallCounterStore
import com.traid.judgment.command.domain.entity.Judgment
import com.traid.judgment.command.domain.vo.JudgmentTarget
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.command.domain.vo.Verdict
import com.traid.judgment.infra.adapter.DecisionModelRegistry
import com.traid.judgment.infra.persistence.JudgmentEntity
import com.traid.judgment.infra.persistence.JudgmentJpaRepository
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.ModelUsageView
import com.traid.judgment.query.VerdictView
import com.traid.support.config.TraidProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

private val SEOUL: ZoneId = Market.KR.zone()

@Repository
@Transactional(readOnly = true)
class JudgmentQueryJpa(
    private val jpa: JudgmentJpaRepository,
    private val policy: ThresholdPolicy,
    private val props: TraidProperties,
    private val registry: DecisionModelRegistry,
    private val counters: CallCounterStore,
    private val clock: Clock,
) : JudgmentQuery {
    /** 기동할 때 한 번 정한다. 모델의 켜짐 여부는 설정으로만 바뀌므로 실행 중에는 같다. */
    private val primary: String =
        registry.primaryModelId(props.judgment.primaryModel).also {
            if (it != props.judgment.primaryModel) {
                LoggerFactory
                    .getLogger(JudgmentQueryJpa::class.java)
                    .warn("Primary model '{}' is not enabled; using '{}' instead (set PRIMARY_MODEL)", props.judgment.primaryModel, it)
            }
        }

    override fun forArticles(ids: Collection<UUID>): Map<UUID, List<JudgmentView>> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jpa
                .findByArticleIdIn(ids)
                .map { it.toDomain() }
                .sortedBy { it.judgedAt }
                .map { it.toView() }
                .groupBy { it.articleId }
        }

    override fun byIds(ids: Collection<UUID>): List<JudgmentView> =
        if (ids.isEmpty()) emptyList() else jpa.findAllById(ids).map { it.toDomain().toView() }

    override fun modelUsage(): List<ModelUsageView> {
        val month = YearMonth.from(clock.instant().atZone(SEOUL))
        return registry.models.map {
            ModelUsageView(it.modelId, it.enabled, counters.count(it.modelId, month), registry.limits[it.modelId])
        }
    }

    override fun primaryModelId(): String = primary

    override fun all(
        from: Instant,
        to: Instant,
    ): List<JudgmentView> = jpa.findByJudgedAtGreaterThanEqualAndJudgedAtLessThanOrderByJudgedAtAsc(from, to).map { it.toDomain().toView() }

    private fun Judgment.toView(): JudgmentView {
        val symbol = (target as? JudgmentTarget.Stock)?.symbol
        return JudgmentView(
            id = id,
            articleId = articleId,
            targetSymbol = symbol,
            targetMarket = target.market(),
            modelId = modelId,
            verdict = VerdictView.valueOf(verdict.name),
            probability = probability,
            withheld = isWithheld(policy),
            reason = reason,
            publishedAt = publishedAt,
            judgedAt = judgedAt,
            late = late,
            backfill = backfill,
            promptVersion = promptVersion,
        )
    }
}

private fun JudgmentEntity.toDomain(): Judgment =
    Judgment(
        id = id,
        articleId = articleId,
        target = targetOf(),
        modelId = modelId,
        promptVersion = promptVersion,
        verdict = Verdict.valueOf(verdict),
        probability = probability,
        probabilities =
            listOfNotNull(
                probPositive?.let { Verdict.POSITIVE to it },
                probNegative?.let { Verdict.NEGATIVE to it },
                probNeutral?.let { Verdict.NEUTRAL to it },
            ).toMap(),
        reason = reason,
        publishedAt = publishedAt,
        judgedAt = judgedAt,
        late = late,
        backfill = backfill,
        threshold = threshold,
        withheld = withheld,
    )

private fun JudgmentTarget.market(): Market =
    when (this) {
        is JudgmentTarget.Stock -> market
        is JudgmentTarget.MarketWide -> market
    }

private fun JudgmentEntity.targetOf(): JudgmentTarget {
    val market = Market.valueOf(targetMarket)
    return if (targetSymbol == MARKET_WIDE) JudgmentTarget.MarketWide(market) else JudgmentTarget.Stock(Symbol(targetSymbol), market)
}

private const val MARKET_WIDE = ""
