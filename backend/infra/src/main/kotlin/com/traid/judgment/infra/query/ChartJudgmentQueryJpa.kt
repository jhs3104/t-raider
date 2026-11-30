package com.traid.judgment.infra.query

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.entity.ChartJudgment
import com.traid.judgment.command.domain.vo.ChartDirection
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.infra.persistence.ChartJudgmentEntity
import com.traid.judgment.infra.persistence.ChartJudgmentJpaRepository
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.judgment.query.ChartJudgmentView
import com.traid.support.http.HttpClients
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
@Transactional(readOnly = true)
class ChartJudgmentQueryJpa(
    private val jpa: ChartJudgmentJpaRepository,
    private val policy: ThresholdPolicy,
) : ChartJudgmentQuery {
    override fun forSymbol(
        symbol: Symbol,
        limit: Int,
    ): List<ChartJudgmentView> = jpa.findBySymbolOrderByJudgedAtDesc(symbol.value, PageRequest.of(0, limit)).map { it.toDomain().toView() }

    override fun since(from: Instant): List<ChartJudgmentView> =
        jpa.findByJudgedAtGreaterThanEqualOrderByJudgedAtAsc(from).map {
            it.toDomain().toView()
        }

    private fun ChartJudgment.toView() =
        ChartJudgmentView(
            id,
            symbol,
            market,
            exchange?.name,
            asOfBar,
            modelId,
            promptVersion,
            direction.name,
            probability,
            isWithheld(policy),
            reasons,
            keyLevel,
            judgedAt,
        )
}

private fun ChartJudgmentEntity.toDomain() =
    ChartJudgment(
        id,
        Symbol(symbol),
        Market.valueOf(market),
        exchange?.let { runCatching { Exchange.valueOf(it) }.getOrNull() },
        barInterval,
        asOfBar,
        modelId,
        promptVersion,
        ChartDirection.valueOf(direction),
        probability,
        HttpClients.json.readTree(reasons).let { n -> (0 until n.size()).map { n.get(it).asString() } },
        keyLevel,
        inputSnapshot,
        judgedAt,
        threshold,
        withheld,
    )
