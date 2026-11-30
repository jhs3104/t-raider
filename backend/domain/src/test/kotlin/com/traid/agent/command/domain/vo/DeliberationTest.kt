package com.traid.agent.command.domain.vo

import com.traid.agent.command.domain.service.CanonicalJson
import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 협의(ADR-0022)의 고정 출력, 단계 사이에 넘기는 필드, 메시지 모양. */
class DeliberationTest {
    private val asOf = Instant.parse("2026-11-25T01:12:00Z")
    private val trigger = UUID.randomUUID()
    private val pending = UUID.randomUUID()
    private val judgmentId = UUID.randomUUID()
    private val moodId = UUID.randomUUID()

    private val snapshot =
        OpinionInputSnapshot(
            symbol = Symbol("005930"),
            market = Market.KR,
            name = "삼성전자",
            asOf = asOf,
            holding = HoldingFacts(false),
            events =
                listOf(
                    EventFacts(
                        trigger,
                        EventKind.NEWS,
                        EventRole.TRIGGER,
                        asOf.minus(Duration.ofMinutes(30)),
                        2,
                        judgment = JudgmentFacts(judgmentId, JudgmentDirection.POSITIVE, 0.86, false, "jev"),
                    ),
                ),
            recentJudgments5d = JudgmentCounts(1, 0, 0, 0),
            chart = null,
            mood = MoodFacts(moodId, MoodState.NEUTRAL, 0.62, LocalDate.parse("2026-11-25")),
        )

    private fun opinionOutput(
        basis: Map<String, Any?> = mapOf("news" to true, "disclosure" to false, "chart" to true, "mood" to false, "holding" to false),
        probability: Any = BigDecimal("0.81"),
    ): Map<String, Any?> =
        mapOf(
            "action" to "buy",
            "probability" to probability,
            "basis" to basis,
            "reasons" to listOf("CANARY-DRAFT-REASON"),
        )

    private fun reviewOutput(
        challenges: List<String> = listOf("MOOD_AGAINST", "CHART_EXTENDED"),
        requests: List<String> = listOf("LONGER_CHART"),
        adjustment: Any = BigDecimal("-0.10"),
    ): Map<String, Any?> =
        mapOf(
            "challenges" to challenges,
            "requests" to requests,
            "probabilityAdjustment" to adjustment,
            "reasons" to listOf("CANARY-REVIEW-REASON"),
        )

    private fun valid(v: Validation): Validation.Valid = assertIs<Validation.Valid>(v)

    private fun invalid(v: Validation): Validation.Invalid = assertIs<Validation.Invalid>(v)

    @Test
    fun basisIsFiveFlagsWithOneToThreeOn() {
        val ok = DeliberatedOpinion.from(valid(OutputSchema.OPINION_V3.validate(opinionOutput())))
        assertEquals(setOf(OpinionBasis.NEWS, OpinionBasis.CHART), ok.basis)

        val none = mapOf("news" to false, "disclosure" to false, "chart" to false, "mood" to false, "holding" to false)
        assertEquals(RejectionReason.SCHEMA_INVALID, invalid(OutputSchema.OPINION_V3.validate(opinionOutput(none))).reason)
        val four = mapOf("news" to true, "disclosure" to true, "chart" to true, "mood" to true, "holding" to false)
        assertEquals(RejectionReason.SCHEMA_INVALID, invalid(OutputSchema.OPINION_V3.validate(opinionOutput(four))).reason)
        val missing = mapOf("news" to true, "disclosure" to false, "chart" to false, "mood" to false)
        assertEquals(RejectionReason.SCHEMA_INVALID, invalid(OutputSchema.OPINION_V3.validate(opinionOutput(missing))).reason)
        val extra = mapOf("news" to true, "disclosure" to false, "chart" to false, "mood" to false, "holding" to false, "gut" to true)
        assertEquals(RejectionReason.SCHEMA_INVALID, invalid(OutputSchema.OPINION_V3.validate(opinionOutput(extra))).reason)
        // 칸 값은 true/false만
        val text = mapOf("news" to "yes", "disclosure" to false, "chart" to false, "mood" to false, "holding" to false)
        assertEquals(RejectionReason.SCHEMA_INVALID, invalid(OutputSchema.OPINION_V3.validate(opinionOutput(text))).reason)
        // 옛 배열 모양은 v3 스키마 위반이다
        val array = opinionOutput() + ("basis" to listOf("news"))
        assertEquals(RejectionReason.SCHEMA_INVALID, invalid(OutputSchema.OPINION_V3.validate(array)).reason)
    }

    @Test
    fun theOpinionV3FormatDescribesFiveRequiredBooleans() {
        @Suppress("UNCHECKED_CAST")
        val basis = (OutputSchema.OPINION_V3.format()["properties"] as Map<String, Map<String, Any>>)["basis"]!!
        assertEquals("object", basis["type"])
        assertEquals(listOf("news", "disclosure", "chart", "mood", "holding"), basis["required"])
        assertEquals(false, basis["additionalProperties"])
    }

    @Test
    fun reviewCodesAreEnumsAndDuplicatesAndRangesAreRejected() {
        val ok = OpinionReview.from(valid(OutputSchema.REVIEW.validate(reviewOutput())))!!
        assertEquals(listOf(ReviewChallenge.MOOD_AGAINST, ReviewChallenge.CHART_EXTENDED), ok.challenges)
        assertTrue(ok.challenged)
        assertEquals(OpinionReview.LABEL_CHALLENGE, ok.label)

        val dup = reviewOutput(challenges = listOf("MOOD_AGAINST", "MOOD_AGAINST"))
        assertEquals(RejectionReason.SCHEMA_INVALID, invalid(OutputSchema.REVIEW.validate(dup)).reason)
        val dupRequest = reviewOutput(requests = listOf("LONGER_CHART", "LONGER_CHART"))
        assertEquals(RejectionReason.SCHEMA_INVALID, invalid(OutputSchema.REVIEW.validate(dupRequest)).reason)
        val unknown = reviewOutput(challenges = listOf("BUY_NOW"))
        assertEquals(RejectionReason.ENUM_UNKNOWN, invalid(OutputSchema.REVIEW.validate(unknown)).reason)
        val unknownRequest = reviewOutput(requests = listOf("FETCH_URL"))
        assertEquals(RejectionReason.ENUM_UNKNOWN, invalid(OutputSchema.REVIEW.validate(unknownRequest)).reason)
        val tooMany = reviewOutput(challenges = listOf("MOOD_AGAINST", "CHART_EXTENDED", "CHART_BROKEN", "THIN_EVIDENCE"))
        assertEquals(RejectionReason.TOO_LONG, invalid(OutputSchema.REVIEW.validate(tooMany)).reason)
        val tooManyRequests = reviewOutput(requests = listOf("LONGER_CHART", "SECTOR_MOVE", "DISCLOSURE_CHECK"))
        assertEquals(RejectionReason.TOO_LONG, invalid(OutputSchema.REVIEW.validate(tooManyRequests)).reason)
        // 조정 폭은 비대칭: -0.30 ~ +0.10
        assertEquals(
            RejectionReason.OUT_OF_RANGE,
            invalid(OutputSchema.REVIEW.validate(reviewOutput(adjustment = BigDecimal("0.11")))).reason,
        )
        assertEquals(
            RejectionReason.OUT_OF_RANGE,
            invalid(OutputSchema.REVIEW.validate(reviewOutput(adjustment = BigDecimal("-0.31")))).reason,
        )
        valid(OutputSchema.REVIEW.validate(reviewOutput(adjustment = BigDecimal("0.10"))))
        valid(OutputSchema.REVIEW.validate(reviewOutput(adjustment = BigDecimal("-0.30"))))
        // NONE은 혼자만
        assertNull(OpinionReview.from(valid(OutputSchema.REVIEW.validate(reviewOutput(challenges = listOf("NONE", "MOOD_AGAINST"))))))
    }

    @Test
    fun theReviewFormatCarriesDecimalBounds() {
        @Suppress("UNCHECKED_CAST")
        val adj = (OutputSchema.REVIEW.format()["properties"] as Map<String, Map<String, Any>>)["probabilityAdjustment"]!!
        assertEquals("{\"maximum\":0.1,\"minimum\":-0.3,\"type\":\"number\"}", CanonicalJson.write(adj))
    }

    @Test
    fun noChallengeAndNoRequestCopiesTheDraft() {
        val none = OpinionReview(listOf(ReviewChallenge.NONE), emptyList(), BigDecimal.ZERO, emptyList())
        assertTrue(none.copyDraft)
        assertFalse(none.challenged)
        assertEquals(OpinionReview.LABEL_NONE, none.label)
        assertTrue(OpinionReview(emptyList(), emptyList(), BigDecimal.ZERO, emptyList()).copyDraft)
        assertFalse(
            OpinionReview(listOf(ReviewChallenge.NONE), listOf(FollowUpRequest.SECTOR_MOVE), BigDecimal.ZERO, emptyList()).copyDraft,
        )
        assertFalse(OpinionReview(listOf(ReviewChallenge.THIN_EVIDENCE), emptyList(), BigDecimal.ZERO, emptyList()).copyDraft)
    }

    @Test
    fun theFinalCannotRiseMoreThanATenthOverTheDraft() {
        assertTrue(DeliberatedOpinion.finalRiseAllowed(BigDecimal("0.70"), BigDecimal("0.80")))
        assertFalse(DeliberatedOpinion.finalRiseAllowed(BigDecimal("0.70"), BigDecimal("0.8001")))
        assertTrue(DeliberatedOpinion.finalRiseAllowed(BigDecimal("0.70"), BigDecimal("0.40")))

        fun op(
            a: OpinionAction,
            p: String,
        ) = DeliberatedOpinion(a, BigDecimal(p), setOf(OpinionBasis.entries.first()), emptyList())
        // 방향이 바뀌면 초안 확률 이하여야 한다(관망 0.85 → 매수 0.95는 버림, 매수 0.80은 받음).
        assertFalse(DeliberatedOpinion.finalAllowed(op(OpinionAction.HOLD, "0.85"), op(OpinionAction.BUY, "0.95")))
        assertFalse(DeliberatedOpinion.finalAllowed(op(OpinionAction.HOLD, "0.85"), op(OpinionAction.BUY, "0.86")))
        assertTrue(DeliberatedOpinion.finalAllowed(op(OpinionAction.HOLD, "0.85"), op(OpinionAction.BUY, "0.80")))
        // 방향이 같으면 0.10까지 오를 수 있다.
        assertTrue(DeliberatedOpinion.finalAllowed(op(OpinionAction.BUY, "0.70"), op(OpinionAction.BUY, "0.80")))
    }

    @Test
    fun followUpRunsOnlyTheFirstAllowedRequest() {
        assertNull(FollowUpFacts.plan(emptyList()))
        val (run, skipped) = FollowUpFacts.plan(listOf(FollowUpRequest.SECTOR_MOVE, FollowUpRequest.LONGER_CHART))!!
        assertEquals(FollowUpRequest.SECTOR_MOVE, run)
        assertEquals(listOf(FollowUpRequest.LONGER_CHART), skipped)
    }

    private fun keys(
        value: Any?,
        out: MutableList<String> = mutableListOf(),
    ): List<String> {
        when (value) {
            is Map<*, *> ->
                value.forEach { (k, v) ->
                    out += k.toString()
                    keys(v, out)
                }
            is List<*> -> value.forEach { keys(it, out) }
        }
        return out
    }

    @Test
    fun freeTextNeverReachesTheNextStep() {
        val draft = DeliberatedOpinion.from(valid(OutputSchema.OPINION_V3.validate(opinionOutput())))
        val review = OpinionReview.from(valid(OutputSchema.REVIEW.validate(reviewOutput())))!!
        val followUp =
            FollowUpFacts(
                FollowUpRequest.LONGER_CHART,
                FollowUpStatus.DONE,
                emptyList(),
                chart60 = LongerChartFacts(LocalDate.parse("2026-11-24"), 60, 12.3, 4.5, -3.2, 18.0),
            )
        val reviewInput = ReviewInput(snapshot, draft).toMap()
        val finalInput = FinalInput(snapshot, draft, review, followUp).toMap()
        for (input in listOf(reviewInput, finalInput)) {
            val text = CanonicalJson.write(input)
            assertFalse(text.contains("CANARY"), "a model's reasons must not enter the next prompt: $text")
            assertFalse(keys(input).any { it.contains("reason", ignoreCase = true) })
        }
        assertEquals(mapOf("action" to "buy", "probability" to BigDecimal("0.81"), "basis" to draft.basisFlags()), reviewInput["draft"])
        // 최종은 반박 코드와 조정만 받는다(요청은 되묻기 결과로 대신한다).
        assertEquals(
            mapOf("challenges" to listOf("MOOD_AGAINST", "CHART_EXTENDED"), "probabilityAdjustment" to BigDecimal("-0.10")),
            finalInput["review"],
        )
        assertEquals("LONGER_CHART", (finalInput["followUp"] as Map<*, *>)["request"])
    }

    private fun context() =
        DeliberationContext(
            deliberationId = UUID.randomUUID(),
            modelId = "ollama:qwen3:30b",
            snapshot = snapshot,
            triggerClusterId = trigger,
            consumedClusterIds = listOf(trigger, pending),
            triggerFirstPublishedAt = asOf.minus(Duration.ofMinutes(30)),
            threshold = BigDecimal("0.6"),
            lateAfter = Duration.ofHours(6),
        )

    @Test
    fun stepsLinkTheirClustersWithoutConsumingThemAndReplyToThePreviousStep() {
        val ctx = context()
        val draft = DeliberatedOpinion(OpinionAction.BUY, BigDecimal("0.81"), setOf(OpinionBasis.NEWS), listOf("r"))
        val review =
            OpinionReview(listOf(ReviewChallenge.MOOD_AGAINST), listOf(FollowUpRequest.LONGER_CHART), BigDecimal("-0.10"), listOf("r"))
        val d = ctx.draft(UUID.randomUUID(), draft, 3000, asOf)
        val r = ctx.review(UUID.randomUUID(), d.id, draft, review, 2500, asOf.plusSeconds(4))
        val input = FinalInput(snapshot, draft, review, null)
        val f = ctx.final(UUID.randomUUID(), r.id, draft.copy(probability = BigDecimal("0.74")), input, false, 2800, asOf.plusSeconds(8))

        for (m in listOf(d, r, f)) {
            assertEquals(ctx.deliberationId, m.deliberationId)
            assertEquals(trigger, m.triggerClusterId)
            assertTrue(m.inputs.none { it.kind == InputKind.TRIGGER_CLUSTER }, "deliberation steps never consume clusters")
            assertTrue(m.inputs.contains(AgentMessageInput.of(InputKind.CLUSTER, trigger)))
            assertTrue(m.inputs.contains(AgentMessageInput.of(InputKind.CLUSTER, pending)))
            assertTrue(m.inputs.contains(AgentMessageInput.of(InputKind.JUDGMENT, judgmentId)))
            assertTrue(m.inputs.contains(AgentMessageInput.of(InputKind.MESSAGE, moodId)))
        }
        assertEquals(DeliberationStep.DRAFT to AgentKind.TRADE_OPINION, d.step to d.agent)
        assertEquals("opinion-v3", d.promptVersion)
        assertEquals(DeliberationStep.REVIEW to AgentKind.OPINION_REVIEW, r.step to r.agent)
        assertEquals("review-v1", r.promptVersion)
        assertEquals("challenge", r.label)
        assertEquals(0, BigDecimal("0.71").compareTo(r.probability), "review stores the suggested probability")
        assertFalse(r.withheld)
        assertTrue(r.inputs.contains(AgentMessageInput.of(InputKind.REPLY_TO, d.id)))
        assertEquals(DeliberationStep.FINAL, f.step)
        assertTrue(f.inputs.contains(AgentMessageInput.of(InputKind.REPLY_TO, r.id)))
        assertFalse(f.copiedFromDraft)
        assertEquals(
            mapOf("news" to true, "disclosure" to false, "chart" to false, "mood" to false, "holding" to false),
            d.payload["basis"],
        )
    }

    @Test
    fun aCopiedFinalHasNoLatencyAndIsMarked() {
        val ctx = context()
        val draft = DeliberatedOpinion(OpinionAction.BUY, BigDecimal("0.81"), setOf(OpinionBasis.NEWS), listOf("r"))
        val review = OpinionReview(listOf(ReviewChallenge.NONE), emptyList(), BigDecimal.ZERO, listOf("r"))
        val f = ctx.final(UUID.randomUUID(), UUID.randomUUID(), draft, FinalInput(snapshot, draft, review, null), true, 999, asOf)
        assertTrue(f.copiedFromDraft)
        assertNull(f.latencyMs)
        assertEquals(0, BigDecimal("0.81").compareTo(f.probability))
    }

    @Test
    fun theMessageRefusesInconsistentSteps() {
        val d =
            context().draft(
                UUID.randomUUID(),
                DeliberatedOpinion(OpinionAction.BUY, BigDecimal("0.8"), setOf(OpinionBasis.NEWS), emptyList()),
                null,
                asOf,
            )
        // 단계가 묶음을 소비하면 안 된다
        assertFailsWith<IllegalArgumentException> { d.copy(inputs = d.inputs + AgentMessageInput.of(InputKind.TRIGGER_CLUSTER, trigger)) }
        // 협의 ID 없는 단계
        assertFailsWith<IllegalArgumentException> { d.copy(deliberationId = null) }
        // 초안 복사는 최종만
        assertFailsWith<IllegalArgumentException> { d.copy(copiedFromDraft = true) }
        // 검토 단계는 의견 에이전트가 아니다
        assertFailsWith<IllegalArgumentException> { d.copy(step = DeliberationStep.REVIEW) }
        // 한 번짜리 의견은 단계가 없고 협의 ID도 없다
        assertFailsWith<IllegalArgumentException> { d.copy(step = null) }
        assertNotNull(d)
    }
}
