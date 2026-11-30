package com.traid.judgment.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.application.CallCounterStore
import com.traid.judgment.command.domain.entity.Judgment
import com.traid.judgment.command.domain.repository.JudgmentRepository
import com.traid.judgment.command.domain.vo.JudgmentTarget
import com.traid.judgment.command.domain.vo.Verdict
import com.traid.support.text.takeUtf16Safe
import jakarta.persistence.EntityManager
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.YearMonth
import java.util.UUID

private const val REASON_MAX = 500

private const val IN_CHUNK = 500

private const val MARKET_WIDE = ""

@Repository
@Transactional
class JudgmentRepositoryJpa(
    private val jpa: JudgmentJpaRepository,
    private val em: EntityManager,
) : JudgmentRepository {
    @Transactional(readOnly = true)
    override fun judgedPairs(
        articleIds: Collection<UUID>,
        modelId: String,
        promptVersion: String,
    ): Set<Pair<UUID, JudgmentTarget>> =
        if (articleIds.isEmpty()) {
            emptySet()
        } else {
            articleIds
                .chunked(IN_CHUNK)
                .flatMap { jpa.findByArticleIdInAndModelIdAndPromptVersion(it, modelId, promptVersion) }
                .mapTo(HashSet()) { it.articleId to it.targetOf() }
        }

    /** INSERT만 한다. 저장한 판정은 고치지 않는다. */
    override fun save(j: Judgment) {
        require(j.threshold != null && j.withheld != null) { "judgment ${j.id} is not decided; call decidedWith before saving" }
        em.persist(j.toEntity())
        em.flush()
    }
}

@Repository
class CallCounterStoreJdbc(
    private val jdbc: JdbcTemplate,
) : CallCounterStore {
    override fun count(
        modelId: String,
        month: YearMonth,
    ): Int =
        jdbc
            .query(
                "select call_count from call_counter where model_id = ? and month_key = ?",
                { rs, _ -> rs.getInt(1) },
                modelId,
                month.toString(),
            ).firstOrNull() ?: 0

    override fun increment(
        modelId: String,
        month: YearMonth,
    ) {
        val key = month.toString()
        if (bump(modelId, key) > 0) return
        try {
            jdbc.update("insert into call_counter (model_id, month_key, call_count) values (?, ?, 1)", modelId, key)
        } catch (_: DuplicateKeyException) {
            check(bump(modelId, key) > 0) { "call counter row vanished" }
        }
    }

    private fun bump(
        modelId: String,
        key: String,
    ) = jdbc.update("update call_counter set call_count = call_count + 1 where model_id = ? and month_key = ?", modelId, key)
}

private fun JudgmentTarget.symbolKey(): String =
    when (this) {
        is JudgmentTarget.Stock -> symbol.value
        is JudgmentTarget.MarketWide -> MARKET_WIDE
    }

private fun JudgmentTarget.market(): Market =
    when (this) {
        is JudgmentTarget.Stock -> market
        is JudgmentTarget.MarketWide -> market
    }

private fun Judgment.toEntity() =
    JudgmentEntity(
        id = id,
        articleId = articleId,
        targetSymbol = target.symbolKey(),
        targetMarket = target.market().name,
        modelId = modelId,
        promptVersion = promptVersion,
        verdict = verdict.name,
        probability = probability,
        probPositive = probabilities[Verdict.POSITIVE],
        probNegative = probabilities[Verdict.NEGATIVE],
        probNeutral = probabilities[Verdict.NEUTRAL],
        reason = reason?.takeUtf16Safe(REASON_MAX),
        publishedAt = publishedAt,
        judgedAt = judgedAt,
        late = late,
        backfill = backfill,
        threshold = threshold,
        withheld = withheld,
    )

private fun JudgmentEntity.targetOf(): JudgmentTarget {
    val market = Market.valueOf(targetMarket)
    return if (targetSymbol == MARKET_WIDE) JudgmentTarget.MarketWide(market) else JudgmentTarget.Stock(Symbol(targetSymbol), market)
}
