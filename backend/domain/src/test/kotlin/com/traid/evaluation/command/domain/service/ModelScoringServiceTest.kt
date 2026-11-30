package com.traid.evaluation.command.domain.service

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.command.domain.entity.ArticleLabel
import com.traid.evaluation.command.domain.vo.LabelTarget
import com.traid.evaluation.command.domain.vo.LabelValue
import com.traid.evaluation.command.domain.vo.LabeledCase
import com.traid.evaluation.command.domain.vo.ModelAnswer
import com.traid.evaluation.command.domain.vo.ModelVerdict
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ModelScoringServiceTest {
    private val t1 = Instant.parse("2026-11-10T00:00:00Z")
    private val t2 = Instant.parse("2026-11-10T06:00:00Z")

    private fun ans(
        v: ModelVerdict,
        p: Double,
        withheld: Boolean = false,
        at: Instant = t1,
        model: String = "jev",
        prompt: String = "v1",
    ) = ModelAnswer(model, prompt, v, p, withheld, at)

    private val fixture =
        listOf(
            LabeledCase(
                LabelValue.POSITIVE,
                Market.KR,
                listOf(ans(ModelVerdict.POSITIVE, 0.9), ans(ModelVerdict.POSITIVE, 0.7, model = "kev")),
            ),
            LabeledCase(LabelValue.POSITIVE, Market.KR, listOf(ans(ModelVerdict.NEGATIVE, 0.7))),
            LabeledCase(LabelValue.NEGATIVE, Market.US, listOf(ans(ModelVerdict.NEGATIVE, 0.65))),
            LabeledCase(LabelValue.NEUTRAL, Market.KR, listOf(ans(ModelVerdict.POSITIVE, 0.55, withheld = true))),
            // 같은 모델이 두 번 답했다: 이른 것(NEGATIVE)만 쓴다.
            LabeledCase(
                LabelValue.NEGATIVE,
                Market.US,
                listOf(ans(ModelVerdict.POSITIVE, 0.9, at = t2), ans(ModelVerdict.NEGATIVE, 0.8, at = t1)),
            ),
        )

    private val jev get() = ModelScoringService.score(fixture).single { it.modelId == "jev" }

    @Test
    fun countsAndAccuracyIgnoreWithheld() {
        assertEquals(5, jev.nLabeled)
        assertEquals(5, jev.nJudged)
        assertEquals(1, jev.nWithheld)
        assertEquals(0.2, jev.withheldRate)
        assertEquals(4, jev.nScored)
        assertEquals(3, jev.correct)
        assertEquals(0.75, jev.accuracy)
    }

    @Test
    fun confusionMatrixIsActualByPredicted() {
        // 순서는 POSITIVE, NEGATIVE, NEUTRAL. 판단 보류는 뺀다.
        assertEquals(listOf(listOf(1, 1, 0), listOf(0, 2, 0), listOf(0, 0, 0)), jev.confusion)
    }

    @Test
    fun precisionAndRecallPerClass() {
        val c = jev.classes.associateBy { it.label }
        assertEquals(1.0, c.getValue(LabelValue.POSITIVE).precision)
        assertEquals(0.5, c.getValue(LabelValue.POSITIVE).recall)
        assertEquals(2.0 / 3, c.getValue(LabelValue.NEGATIVE).precision)
        assertEquals(1.0, c.getValue(LabelValue.NEGATIVE).recall)
        assertNull(c.getValue(LabelValue.NEUTRAL).precision)
        assertNull(c.getValue(LabelValue.NEUTRAL).recall)
        assertEquals(0, c.getValue(LabelValue.NEUTRAL).support)
    }

    @Test
    fun calibrationBucketsIncludeWithheldAndCountN() {
        val b = jev.calibration.associateBy { it.key }
        assertEquals(listOf("0.5-0.6", "0.6-0.7", "0.7-0.8", "0.8-0.9", "0.9-1.0"), jev.calibration.map { it.key })
        assertEquals(1 to 0, b.getValue("0.5-0.6").let { it.n to it.correct })
        assertEquals(1 to 1, b.getValue("0.6-0.7").let { it.n to it.correct })
        assertEquals(1 to 0, b.getValue("0.7-0.8").let { it.n to it.correct })
        assertEquals(1.0, b.getValue("0.8-0.9").accuracy)
        assertEquals(1.0, b.getValue("0.9-1.0").accuracy)
    }

    @Test
    fun probabilityOfExactlyOneFallsInTopBucket() {
        val s =
            ModelScoringService
                .score(
                    listOf(LabeledCase(LabelValue.POSITIVE, Market.KR, listOf(ans(ModelVerdict.POSITIVE, 1.0)))),
                ).single()
        assertEquals(1, s.calibration.single { it.key == "0.9-1.0" }.n)
    }

    @Test
    fun belowHalfGetsItsOwnLeadingBucket() {
        val s =
            ModelScoringService
                .score(
                    listOf(LabeledCase(LabelValue.POSITIVE, Market.KR, listOf(ans(ModelVerdict.POSITIVE, 0.4, withheld = true)))),
                ).single()
        assertEquals("0.0-0.5", s.calibration.first().key)
        assertEquals(1, s.calibration.first().n)
    }

    @Test
    fun splitsByMarket() {
        val m = jev.byMarket.associateBy { it.market }
        assertEquals(
            listOf(3, 3, 1, 2, 0.5),
            m.getValue(Market.KR).let { listOf(it.nLabeled, it.nJudged, it.nWithheld, it.nScored, it.accuracy) },
        )
        assertEquals(
            listOf(2, 2, 0, 2, 1.0),
            m.getValue(Market.US).let { listOf(it.nLabeled, it.nJudged, it.nWithheld, it.nScored, it.accuracy) },
        )
    }

    @Test
    fun modelsWithOtherPromptVersionsAreScoredSeparately() {
        val cases =
            listOf(
                LabeledCase(
                    LabelValue.POSITIVE,
                    Market.KR,
                    listOf(ans(ModelVerdict.POSITIVE, 0.9, prompt = "v1"), ans(ModelVerdict.NEGATIVE, 0.9, prompt = "v2")),
                ),
            )
        val scores = ModelScoringService.score(cases)
        assertEquals(listOf("v1", "v2"), scores.map { it.promptVersion })
        assertEquals(listOf(1.0, 0.0), scores.map { it.accuracy })
    }

    @Test
    fun modelThatJudgedFewerPairsKeepsTotalLabeledCount() {
        val kev = ModelScoringService.score(fixture).single { it.modelId == "kev" }
        assertEquals(5, kev.nLabeled)
        assertEquals(1, kev.nJudged)
    }

    @Test
    fun emptyInputGivesNoModels() {
        assertEquals(emptyList(), ModelScoringService.score(emptyList()))
    }

    @Test
    fun labelRevisionAndTimeChangeOnEdit() {
        val l = ArticleLabel(UUID.randomUUID(), LabelTarget(Symbol("005930"), Market.KR), LabelValue.POSITIVE, t1, " 메모 ")
        assertEquals("메모", l.note)
        assertEquals(1, l.revision)
        l.relabel(LabelValue.NEGATIVE, t2, null)
        assertEquals(LabelValue.NEGATIVE, l.label)
        assertEquals(t2, l.labeledAt)
        assertEquals(2, l.revision)
        assertNull(l.note)
        assertFailsWith<IllegalArgumentException> { l.relabel(LabelValue.NEUTRAL, t2, "x".repeat(501)) }
    }
}
