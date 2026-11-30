package com.traid.market.api.controller

import com.traid.market.api.dto.GlobalIndicatorDto
import com.traid.market.api.dto.GlobalIndicatorsDto
import com.traid.market.api.dto.IndicatorGroupDto
import com.traid.market.query.MarketQuery
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock

@RestController
class GlobalIndicatorController(
    private val market: MarketQuery,
    private val clock: Clock,
) {
    @GetMapping("/api/global-indicators")
    fun globalIndicators(): GlobalIndicatorsDto {
        // 순서는 MarketQuery가 준 그대로(enum 순서)이고, 같은 묶음은 이어져 있다.
        val groups =
            market.globalIndicators().groupBy { it.group }.map { (id, views) ->
                IndicatorGroupDto(
                    id = id,
                    label = views.first().groupLabel,
                    indicators =
                        views.map {
                            GlobalIndicatorDto(
                                id = it.id,
                                label = it.label,
                                unit = it.unit,
                                note = it.note,
                                value = it.value,
                                change = it.change,
                                changeRate = it.changeRate,
                                asOf = it.asOf,
                                granularity = it.granularity,
                                series = it.series,
                                source = it.source,
                                configured = it.configured,
                                status = it.status,
                                statusLabel = it.statusLabel,
                            )
                        },
                )
            }
        return GlobalIndicatorsDto(clock.instant(), groups)
    }
}
