package com.traid.evaluation.command.domain.service

import com.traid.common.Market
import com.traid.evaluation.command.domain.vo.CalibrationBucket
import com.traid.evaluation.command.domain.vo.ClassScore
import com.traid.evaluation.command.domain.vo.LabelValue
import com.traid.evaluation.command.domain.vo.LabeledCase
import com.traid.evaluation.command.domain.vo.MarketScore
import com.traid.evaluation.command.domain.vo.ModelAnswer
import com.traid.evaluation.command.domain.vo.ModelScore
import com.traid.evaluation.command.domain.vo.ModelVerdict

private fun LabelValue.matches(v: ModelVerdict) = name == v.name

private fun ModelVerdict.sameAs(l: LabelValue) = name == l.name

/** 정답과 모델 판정을 맞대어 보는 순수 함수. */
object ModelScoringService {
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
