package com.traid.evaluation.api.controller

import com.traid.evaluation.api.dto.AccuracyDto
import com.traid.evaluation.api.dto.AccuracyRowDto
import com.traid.evaluation.api.dto.ChartAccuracyRowDto
import com.traid.evaluation.query.AccuracyQuery
import com.traid.evaluation.query.ChartAccuracyQuery
import com.traid.evaluation.query.Row
import com.traid.support.web.error.BadRequestException
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class AccuracyController(
    private val accuracy: AccuracyQuery,
    private val chartAccuracy: ChartAccuracyQuery,
) {
    @GetMapping("/api/accuracy")
    fun accuracy(
        @RequestParam(defaultValue = "1") horizon: Int,
        @RequestParam(defaultValue = "false") includeLate: Boolean,
    ): AccuracyDto {
        if (horizon != 1 && horizon != 5) throw BadRequestException("horizon은 1 또는 5만 쓸 수 있습니다")
        val s = accuracy.summary(horizon, includeLate)
        return AccuracyDto(
            horizon,
            includeLate,
            s.byModel.map {
                it.toDto()
            },
            s.byProbabilityBucket.map { it.toDto() },
            s.byMarket.map { it.toDto() },
            s.actionableByModel.map { it.toDto() },
            chartAccuracy.byModel().map { ChartAccuracyRowDto(it.modelId, it.judged, it.hits, it.hitRate, it.withheld) },
        )
    }

    private fun Row.toDto() = AccuracyRowDto(key, judged, hits, hitRate)
}
