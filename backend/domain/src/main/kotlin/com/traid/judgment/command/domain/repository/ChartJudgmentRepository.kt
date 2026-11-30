package com.traid.judgment.command.domain.repository

import com.traid.common.Symbol
import com.traid.judgment.command.domain.entity.ChartJudgment
import java.time.LocalDate

interface ChartJudgmentRepository {
    /** 이미 있으면 덮어쓰지 않고 false를 돌려준다. */
    fun saveIfAbsent(judgment: ChartJudgment): Boolean

    fun find(
        symbol: Symbol,
        asOfBar: LocalDate,
        modelId: String,
        promptVersion: String,
    ): ChartJudgment?
}
