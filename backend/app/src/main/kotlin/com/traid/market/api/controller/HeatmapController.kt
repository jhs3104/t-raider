package com.traid.market.api.controller

import com.traid.market.api.dto.HeatmapDto
import com.traid.market.api.dto.HeatmapItemDto
import com.traid.market.api.dto.HeatmapSectorDto
import com.traid.market.query.HeatmapQuery
import com.traid.market.query.HeatmapView
import com.traid.support.web.error.NotFoundException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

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
