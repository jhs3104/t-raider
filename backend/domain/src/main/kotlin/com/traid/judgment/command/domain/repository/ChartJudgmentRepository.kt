package com.traid.judgment.command.domain.repository

import com.traid.common.Symbol
import com.traid.judgment.command.domain.entity.ChartJudgment
import java.time.LocalDate

interface ChartJudgmentRepository {
    /** (종목, 기준 봉, 모델, 프롬프트 버전)이 이미 있으면 저장하지 않고 false. */
    fun saveIfAbsent(judgment: ChartJudgment): Boolean

    fun find(
        symbol: Symbol,
        asOfBar: LocalDate,
        modelId: String,
        promptVersion: String,
    ): ChartJudgment?
}
