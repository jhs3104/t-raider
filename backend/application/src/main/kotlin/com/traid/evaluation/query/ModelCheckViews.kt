package com.traid.evaluation.query

import com.traid.common.Market
import java.time.Instant
import java.util.UUID

/** 사람이 정한 정답. 모델 판정과 다른 타입이다. */
enum class LabelValueView(
    val label: String,
) {
    POSITIVE("호재"),
    NEGATIVE("악재"),
    NEUTRAL("중립"),
}

/** 정답을 붙이는 대상. symbol이 null이면 그 시장 전체. */
data class LabelTargetView(
    val symbol: String?,
    val name: String,
    val market: Market,
)

/**
 * 정답 표시 대기열의 한 건. 모델의 판정, 확률, 근거는 일부러 넣지 않는다(정답을 먼저 정하게 하려고).
 * 이 타입에 판정 관련 필드를 더하지 않는다. 테스트가 막는다.
 */
data class LabelQueueItemView(
    val articleId: UUID,
    val target: LabelTargetView,
    val title: String,
    val summary: String,
    val publisher: String?,
    val publishedAt: Instant,
    val url: String,
)

/** 이미 표시한 정답. 제목은 실수를 고치려고 보여 준다(기사를 찾지 못하면 null). */
data class LabelEntryView(
    val articleId: UUID,
    val target: LabelTargetView,
    val label: LabelValueView,
    val labeledAt: Instant,
    val note: String?,
    val revision: Int,
    val title: String?,
    val url: String?,
)

data class ClassScoreView(
    val label: LabelValueView,
    val precision: Double?,
    val recall: Double?,
    val support: Int,
)

data class CalibrationBucketView(
    val key: String,
    val n: Int,
    val correct: Int,
    val accuracy: Double?,
)

data class MarketScoreView(
    val market: Market,
    val nLabeled: Int,
    val nJudged: Int,
    val nWithheld: Int,
    val nScored: Int,
    val accuracy: Double?,
)

data class ModelScoreView(
    val modelId: String,
    val promptVersion: String,
    val nLabeled: Int,
    val nJudged: Int,
    val nWithheld: Int,
    val withheldRate: Double?,
    val nScored: Int,
    val correct: Int,
    val accuracy: Double?,
    /** confusion[정답][모델 답], 순서는 [labels]. */
    val confusion: List<List<Int>>,
    val classes: List<ClassScoreView>,
    val calibration: List<CalibrationBucketView>,
    val byMarket: List<MarketScoreView>,
)

data class ModelCheckReportView(
    val nLabeled: Int,
    /** confusion의 행과 열 순서. */
    val labels: List<LabelValueView>,
    val models: List<ModelScoreView>,
)

/** 판정 모델 확인 관문의 진행. 두 시장 모두 목표 건수를 채우면 done(ADR-0019). */
data class ModelCheckGateView(
    val labeledKr: Int,
    val labeledUs: Int,
    val targetPerMarket: Int,
    val done: Boolean,
)

/** 다른 컨텍스트(실거래 통과 기준)에 공개하는 관문 진행 조회. */
interface ModelCheckGateQuery {
    fun status(): ModelCheckGateView
}
