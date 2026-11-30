package com.traid.account.infra.persistence

import com.traid.account.command.domain.entity.ChartDrawing
import com.traid.account.command.domain.repository.ChartDrawingRepository
import com.traid.account.command.domain.vo.DrawingInterval
import com.traid.account.command.domain.vo.DrawingKind
import com.traid.account.command.domain.vo.DrawingPoint
import com.traid.common.Symbol
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "chart_drawing")
class ChartDrawingEntity(
    @Id
    var id: UUID,
    var symbol: String,
    @Column(name = "bar_interval")
    var barInterval: String,
    var kind: String,
    var price: Double?,
    @Column(name = "from_time")
    var fromTime: Instant?,
    @Column(name = "from_price")
    var fromPrice: Double?,
    @Column(name = "to_time")
    var toTime: Instant?,
    @Column(name = "to_price")
    var toPrice: Double?,
    @Column(name = "created_at")
    var createdAt: Instant,
)

interface ChartDrawingJpaRepository : JpaRepository<ChartDrawingEntity, UUID> {
    fun findBySymbolAndBarIntervalOrderByCreatedAtAscIdAsc(
        symbol: String,
        barInterval: String,
    ): List<ChartDrawingEntity>

    fun deleteBySymbolAndBarInterval(
        symbol: String,
        barInterval: String,
    )
}

@Repository
@Transactional
class ChartDrawingRepositoryJpa(
    private val jpa: ChartDrawingJpaRepository,
) : ChartDrawingRepository {
    override fun save(drawing: ChartDrawing) {
        jpa.save(
            ChartDrawingEntity(
                drawing.id,
                drawing.symbol.value,
                drawing.interval.code,
                drawing.kind.name,
                drawing.price,
                drawing.from?.time,
                drawing.from?.price,
                drawing.to?.time,
                drawing.to?.price,
                drawing.createdAt,
            ),
        )
    }

    @Transactional(readOnly = true)
    override fun find(
        symbol: Symbol,
        interval: DrawingInterval,
    ) = jpa.findBySymbolAndBarIntervalOrderByCreatedAtAscIdAsc(symbol.value, interval.code).map {
        ChartDrawing(
            it.id,
            Symbol(it.symbol),
            DrawingInterval.of(it.barInterval)!!,
            DrawingKind.valueOf(it.kind),
            it.price,
            point(it.fromTime, it.fromPrice),
            point(it.toTime, it.toPrice),
            it.createdAt,
        )
    }

    override fun delete(
        symbol: Symbol,
        id: UUID,
    ) {
        // 다른 종목의 선은 지우지 않는다.
        jpa.findById(id).filter { it.symbol == symbol.value }.ifPresent { jpa.delete(it) }
    }

    override fun deleteAll(
        symbol: Symbol,
        interval: DrawingInterval,
    ) = jpa.deleteBySymbolAndBarInterval(symbol.value, interval.code)

    private fun point(
        time: Instant?,
        price: Double?,
    ) = if (time != null && price != null) DrawingPoint(time, price) else null
}
