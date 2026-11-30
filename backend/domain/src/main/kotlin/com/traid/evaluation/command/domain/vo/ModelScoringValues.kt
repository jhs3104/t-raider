package com.traid.evaluation.command.domain.vo

import com.traid.common.Market
import java.time.Instant

enum class ModelVerdict { POSITIVE, NEGATIVE, NEUTRAL }

data class ModelAnswer(
    val modelId: String,
    val promptVersion: String,
    val verdict: ModelVerdict,
    val probability: Double,
    val withheld: Boolean,
    val judgedAt: Instant,
)

/** 한 모델이 여러 번 답했으면 가장 이른 것만 쓴다. */
data class LabeledCase(
    val label: LabelValue,
    val market: Market,
    val answers: List<ModelAnswer>,
)

data class ClassScore(
    val label: LabelValue,
    val precision: Double?,
    val recall: Double?,
    val support: Int,
)

data class CalibrationBucket(
    val key: String,
    val n: Int,
    val correct: Int,
    val accuracy: Double?,
)

data class MarketScore(
    val market: Market,
    val nLabeled: Int,
    val nJudged: Int,
    val nWithheld: Int,
    val nScored: Int,
    val accuracy: Double?,
)

data class ModelScore(
    val modelId: String,
    val promptVersion: String,
    val nLabeled: Int,
    val nJudged: Int,
    val nWithheld: Int,
    val withheldRate: Double?,
    val nScored: Int,
    val correct: Int,
    val accuracy: Double?,
    val confusion: List<List<Int>>,
    val classes: List<ClassScore>,
    val calibration: List<CalibrationBucket>,
    val byMarket: List<MarketScore>,
)
