package com.traid.evaluation.query

import com.traid.common.Market
import java.time.Instant
import java.util.UUID

enum class LabelValueView(
    val label: String,
) {
    POSITIVE("호재"),
    NEGATIVE("악재"),
    NEUTRAL("중립"),
}

data class LabelTargetView(
    val symbol: String?,
    val name: String,
    val market: Market,
)

/** 모델의 판정·확률·근거는 일부러 넣지 않는다(정답을 먼저 정하게). 판정 관련 필드를 더하면 테스트가 막는다. */
data class LabelQueueItemView(
    val articleId: UUID,
    val target: LabelTargetView,
    val title: String,
    val summary: String,
    val publisher: String?,
    val publishedAt: Instant,
    val url: String,
)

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
    val labels: List<LabelValueView>,
    val models: List<ModelScoreView>,
)

/** ADR-0019: 두 시장 모두 목표 건수를 채우면 done. */
data class ModelCheckGateView(
    val labeledKr: Int,
    val labeledUs: Int,
    val targetPerMarket: Int,
    val done: Boolean,
)

interface ModelCheckGateQuery {
    fun status(): ModelCheckGateView
}
