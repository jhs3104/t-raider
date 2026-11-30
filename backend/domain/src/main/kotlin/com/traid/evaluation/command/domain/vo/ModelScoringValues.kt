package com.traid.evaluation.command.domain.vo

import com.traid.common.Market
import java.time.Instant

/** 모델이 낸 판정 방향. 사람의 정답(LabelValue)과는 다른 타입이고, 비교는 [com.traid.evaluation.command.domain.service.ModelScoringService] 안의 `matches`로만 한다. */
enum class ModelVerdict { POSITIVE, NEGATIVE, NEUTRAL }

/** 한 모델이 한 (기사, 대상)에 낸 소급이 아닌 판정. 확률은 그 판정 방향의 확률(0~1). */
data class ModelAnswer(
    val modelId: String,
    val promptVersion: String,
    val verdict: ModelVerdict,
    val probability: Double,
    val withheld: Boolean,
    val judgedAt: Instant,
)

/** 정답이 붙은 (기사, 대상) 하나와 그것에 대한 모델 답들. 한 모델이 여러 번 답했으면 가장 이른 것만 쓴다. */
data class LabeledCase(
    val label: LabelValue,
    val market: Market,
    val answers: List<ModelAnswer>,
)

data class ClassScore(
    val label: LabelValue,
    val precision: Double?,
    val recall: Double?,
    /** 정답이 이 값인 건수(채점 대상 안에서). */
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
    /** 판정한 건 중 판단 보류 비율. 판정이 없으면 null. */
    val withheldRate: Double?,
    /** 판단 보류를 뺀 채점 건수. */
    val nScored: Int,
    val correct: Int,
    val accuracy: Double?,
    /** confusion[정답][모델 답], 순서는 [LabelValue.entries]. 판단 보류는 뺀다. */
    val confusion: List<List<Int>>,
    val classes: List<ClassScore>,
    /** 판단 보류도 넣는다. 0.5 미만이 있으면 맨 앞에 0.0-0.5. */
    val calibration: List<CalibrationBucket>,
    val byMarket: List<MarketScore>,
)
