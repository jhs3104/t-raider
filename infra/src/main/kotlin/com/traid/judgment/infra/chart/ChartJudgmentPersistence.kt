package com.traid.judgment.infra.chart

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.command.domain.ChartDirection
import com.traid.judgment.command.domain.ChartJudgment
import com.traid.judgment.command.domain.ChartJudgmentRepository
import com.traid.judgment.command.domain.ThresholdPolicy
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.judgment.query.ChartJudgmentView
import com.traid.support.http.HttpClients
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.domain.PageRequest
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Entity
@Table(name = "chart_judgment")
class ChartJudgmentEntity(
    @Id
    var id: UUID,
    var symbol: String,
    var market: String,
    var exchange: String?,
    @Column(name = "bar_interval")
    var barInterval: String,
    @Column(name = "as_of_bar")
    var asOfBar: LocalDate,
    @Column(name = "model_id")
    var modelId: String,
    @Column(name = "prompt_version")
    var promptVersion: String,
    var direction: String,
    var probability: BigDecimal,
    /** JSON 배열 글자. */
    var reasons: String,
    @Column(name = "key_level")
    var keyLevel: Double?,
    @Column(name = "input_snapshot")
    var inputSnapshot: String,
    @Column(name = "judged_at")
    var judgedAt: Instant,
    /** 판정할 때 적용한 기준값과 판단 보류 여부. 옛 행은 null이다. */
    var threshold: BigDecimal? = null,
    var withheld: Boolean? = null,
)

interface ChartJudgmentJpaRepository : JpaRepository<ChartJudgmentEntity, UUID> {
    fun findBySymbolAndAsOfBarAndModelIdAndPromptVersion(
        symbol: String,
        asOfBar: LocalDate,
        modelId: String,
        promptVersion: String,
    ): ChartJudgmentEntity?

    fun findBySymbolOrderByJudgedAtDesc(
        symbol: String,
        page: PageRequest,
    ): List<ChartJudgmentEntity>

    fun findByJudgedAtGreaterThanEqualOrderByJudgedAtAsc(from: Instant): List<ChartJudgmentEntity>
}

@Repository
@Transactional
class ChartJudgmentRepositoryJpa(
    private val jpa: ChartJudgmentJpaRepository,
) : ChartJudgmentRepository {
    override fun saveIfAbsent(judgment: ChartJudgment): Boolean {
        val exists =
            jpa.findBySymbolAndAsOfBarAndModelIdAndPromptVersion(
                judgment.symbol.value,
                judgment.asOfBar,
                judgment.modelId,
                judgment.promptVersion,
            )
        if (exists != null) return false
        jpa.saveAndFlush(judgment.toEntity())
        return true
    }

    @Transactional(readOnly = true)
    override fun find(
        symbol: Symbol,
        asOfBar: LocalDate,
        modelId: String,
        promptVersion: String,
    ): ChartJudgment? = jpa.findBySymbolAndAsOfBarAndModelIdAndPromptVersion(symbol.value, asOfBar, modelId, promptVersion)?.toDomain()
}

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

private fun ChartJudgment.toEntity() =
    ChartJudgmentEntity(
        id,
        symbol.value,
        market.name,
        exchange?.name,
        interval,
        asOfBar,
        modelId,
        promptVersion,
        direction.name,
        probability,
        HttpClients.json.writeValueAsString(reasons),
        keyLevel,
        inputSnapshot,
        judgedAt,
        threshold,
        withheld,
    )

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
