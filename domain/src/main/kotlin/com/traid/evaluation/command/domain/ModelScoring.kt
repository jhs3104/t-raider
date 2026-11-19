package com.traid.evaluation.command.domain

import com.traid.common.Market
import java.time.Instant

/** 모델이 낸 판정 방향. 사람의 정답(LabelValue)과는 다른 타입이고, 비교는 [matches]로만 한다. */
enum class ModelVerdict { POSITIVE, NEGATIVE, NEUTRAL }

private fun LabelValue.matches(v: ModelVerdict) = name == v.name

private fun ModelVerdict.sameAs(l: LabelValue) = name == l.name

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

/** 정답과 모델 판정을 맞대어 보는 순수 함수. */
object ModelScoring {
    private val BUCKETS =
        listOf(
            Triple("0.5-0.6", 0.5, 0.6),
            Triple("0.6-0.7", 0.6, 0.7),
            Triple("0.7-0.8", 0.7, 0.8),
            Triple("0.8-0.9", 0.8, 0.9),
            Triple("0.9-1.0", 0.9, 1.0),
        )

    fun score(cases: List<LabeledCase>): List<ModelScore> {
        val earliest =
            cases.map { c ->
                c to
                    c.answers
                        .groupBy { it.modelId to it.promptVersion }
                        .mapValues { (_, v) -> v.minBy { it.judgedAt } }
            }
        val keys =
            earliest
                .flatMap { it.second.keys }
                .distinct()
                .sortedWith(compareBy({ it.first }, { it.second }))
        return keys.map { key ->
            val pairs = earliest.mapNotNull { (c, m) -> m[key]?.let { c to it } }
            scoreOne(key.first, key.second, cases, pairs)
        }
    }

    private fun scoreOne(
        modelId: String,
        promptVersion: String,
        allCases: List<LabeledCase>,
        judged: List<Pair<LabeledCase, ModelAnswer>>,
    ): ModelScore {
        val scored = judged.filter { !it.second.withheld }
        val labels = LabelValue.entries
        val confusion =
            labels.map { actual ->
                labels.map { pred -> scored.count { it.first.label == actual && it.second.verdict.sameAs(pred) } }
            }
        val correct = scored.count { it.first.label.matches(it.second.verdict) }
        val classes =
            labels.mapIndexed { i, l ->
                val predicted = confusion.sumOf { it[i] }
                val actual = confusion[i].sum()
                ClassScore(l, ratio(confusion[i][i], predicted), ratio(confusion[i][i], actual), actual)
            }
        val withheld = judged.size - scored.size
        return ModelScore(
            modelId = modelId,
            promptVersion = promptVersion,
            nLabeled = allCases.size,
            nJudged = judged.size,
            nWithheld = withheld,
            withheldRate = ratio(withheld, judged.size),
            nScored = scored.size,
            correct = correct,
            accuracy = ratio(correct, scored.size),
            confusion = confusion,
            classes = classes,
            calibration = calibration(judged),
            byMarket =
                Market.entries.map { m ->
                    val j = judged.filter { it.first.market == m }
                    val s = j.filter { !it.second.withheld }
                    val c = s.count { it.first.label.matches(it.second.verdict) }
                    MarketScore(m, allCases.count { it.market == m }, j.size, j.size - s.size, s.size, ratio(c, s.size))
                },
        )
    }

    private fun calibration(judged: List<Pair<LabeledCase, ModelAnswer>>): List<CalibrationBucket> {
        fun bucket(
            key: String,
            inside: (Double) -> Boolean,
        ): CalibrationBucket {
            val rows = judged.filter { inside(it.second.probability) }
            val ok = rows.count { it.first.label.matches(it.second.verdict) }
            return CalibrationBucket(key, rows.size, ok, ratio(ok, rows.size))
        }
        val low = bucket("0.0-0.5") { it < 0.5 }
        val main =
            BUCKETS.mapIndexed { i, (key, lo, hi) ->
                // 마지막 구간만 1.0을 포함한다.
                bucket(key) { it >= lo && (it < hi || (i == BUCKETS.lastIndex && it <= hi)) }
            }
        return if (low.n > 0) listOf(low) + main else main
    }

    private fun ratio(
        a: Int,
        b: Int,
    ): Double? = if (b == 0) null else a.toDouble() / b
}
