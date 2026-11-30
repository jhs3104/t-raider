package com.traid.judgment.command.application

import com.traid.judgment.command.domain.vo.ChartDirection
import java.math.BigDecimal

data class ChartAnswer(
    val direction: ChartDirection,
    val probability: BigDecimal,
    val reasons: List<String>,
    val keyLevel: Double?,
)

interface ChartJudgmentModel {
    val modelId: String
    val promptVersion: String
    val enabled: Boolean

    fun judge(snapshotJson: String): ChartAnswer
}

/** 스키마를 어긴 출력. 버리고 기록한다. */
class InvalidModelOutputException(
    message: String,
) : RuntimeException(message)

fun interface JsonWriter {
    fun write(value: Any): String
}
