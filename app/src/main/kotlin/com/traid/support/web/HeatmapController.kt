package com.traid.support.web

import com.traid.market.query.HeatmapQuery
import com.traid.market.query.HeatmapView
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

data class HeatmapItemDto(
    val symbol: String,
    val name: String,
    val weight: Double,
    val changeRate: Double?,
)

data class HeatmapSectorDto(
    val name: String,
    val items: List<HeatmapItemDto>,
)

data class HeatmapDto(
    val index: String,
    val label: String,
    val asOf: Instant?,
    val source: String,
    val sessionStatus: String,
    val sessionLabel: String,
    val sectors: List<HeatmapSectorDto>,
)

@RestController
class HeatmapController(
    private val heatmaps: HeatmapQuery,
) {
    @GetMapping("/api/heatmaps/{index}")
    fun heatmap(
        @PathVariable index: String,
    ): HeatmapDto =
        heatmaps.heatmap(index)?.toDto()
            ?: throw NotFoundException("알 수 없는 지수입니다: $index")

    private fun HeatmapView.toDto() =
        HeatmapDto(
            index,
            label,
            asOf,
            source,
            sessionStatus,
            sessionLabel,
            sectors.map { s -> HeatmapSectorDto(s.name, s.items.map { HeatmapItemDto(it.symbol, it.name, it.weight, it.changeRate) }) },
        )
}
