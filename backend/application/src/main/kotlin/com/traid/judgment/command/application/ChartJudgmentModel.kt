package com.traid.judgment.command.application

import com.traid.judgment.command.domain.vo.ChartDirection
import java.math.BigDecimal

data class ChartAnswer(
    val direction: ChartDirection,
    val probability: BigDecimal,
    val reasons: List<String>,
    val keyLevel: Double?,
)

/**
 * 차트 입력(JSON)을 해석해 방향을 내놓는 모델. 지금은 로컬 Ollama뿐이지만 Jev·Kev를 붙일 수 있게 일반 포트로 둔다.
 * 응답을 받지 못하면 [ModelUnreachableException], 출력이 스키마에 맞지 않으면 [InvalidModelOutputException]을 던진다.
 */
interface ChartJudgmentModel {
    val modelId: String
    val promptVersion: String
    val enabled: Boolean

    fun judge(snapshotJson: String): ChartAnswer
}

/** 모델 출력이 스키마를 지키지 않음. 버리고 기록한다. */
class InvalidModelOutputException(
    message: String,
) : RuntimeException(message)

/** 입력 스냅샷을 JSON 글자로 바꾼다. 직렬화 라이브러리는 infra가 안다. */
fun interface JsonWriter {
    fun write(value: Any): String
}
