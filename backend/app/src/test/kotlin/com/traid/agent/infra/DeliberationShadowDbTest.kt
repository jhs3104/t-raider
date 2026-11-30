package com.traid.agent.infra

import com.traid.agent.command.domain.entity.AgentRejection
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.agent.command.domain.vo.DeliberatedOpinion
import com.traid.agent.command.domain.vo.DeliberationContext
import com.traid.agent.command.domain.vo.FinalInput
import com.traid.agent.command.domain.vo.HoldingFacts
import com.traid.agent.command.domain.vo.JudgmentCounts
import com.traid.agent.command.domain.vo.OpinionAction
import com.traid.agent.command.domain.vo.OpinionBasis
import com.traid.agent.command.domain.vo.OpinionInputSnapshot
import com.traid.agent.command.domain.vo.OpinionReview
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.ReviewChallenge
import com.traid.agent.command.domain.vo.TradeOpinion
import com.traid.agent.infra.persistence.JdbcAgentMessageStore
import com.traid.agent.query.DeliberationStepView
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.DbTest
import com.traid.trading.infra.file.TradingRulesLoader
import com.traid.trading.infra.persistence.ViewOpinionSource
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 협의 1단계(그림자, ADR-0022)의 DB 보장. 엔진은 계약 뷰 `trading_opinion_v`로만 의견을 읽는다:
 * 초안과 검토는 뷰에 보이지 않고, 최종은 보이지만 출고 규칙 파일이 `opinion-v2`를 고정하므로 엔진이 고르는 의견은 그대로다.
 * agent_message는 지울 수 없으므로(트리거) 테스트마다 새 ID를 쓰고 그 ID로만 본다.
 */
class DeliberationShadowDbTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    @Autowired lateinit var store: JdbcAgentMessageStore

    @Autowired lateinit var rejections: AgentRejectionRepository

    private val rules = TradingRulesLoader.load(null).rules
    private val model = rules.opinion.model
    private val now = Instant.parse("2026-11-25T01:30:00Z")

    private fun snapshot(symbol: String) =
        OpinionInputSnapshot(
            symbol = Symbol(symbol),
            market = Market.KR,
            name = symbol,
            asOf = now,
            holding = HoldingFacts(false),
            events = emptyList(),
            recentJudgments5d = JudgmentCounts(1, 0, 0, 0),
            chart = null,
            mood = null,
        )

    private class Saved(
        val trigger: UUID,
        val oneShotId: UUID,
        val draftId: UUID,
        val reviewId: UUID,
        val finalId: UUID?,
    )

    /** 같은 묶음에 한 번짜리 의견(v2, 매수 0.83)과 협의(v3 초안 0.95 → 검토 → 최종 0.90)를 넣는다. */
    private fun saveShadowPair(
        symbol: String = "005930",
        withFinal: Boolean = true,
    ): Saved {
        val trigger = UUID.randomUUID()
        val s = snapshot(symbol)
        val oneShot =
            TradeOpinion.message(
                UUID.randomUUID(),
                TradeOpinion(OpinionAction.BUY, BigDecimal("0.83"), listOf("news"), listOf("r")),
                model,
                s,
                trigger,
                emptyList(),
                now.minus(Duration.ofMinutes(30)),
                BigDecimal("0.6"),
                Duration.ofHours(6),
                1000,
                now,
            )
        assertTrue(store.insert(oneShot))
        val ctx =
            DeliberationContext(
                UUID.randomUUID(),
                model,
                s,
                trigger,
                listOf(trigger),
                now.minus(Duration.ofMinutes(30)),
                BigDecimal("0.6"),
                Duration.ofHours(6),
            )
        val draft = DeliberatedOpinion(OpinionAction.BUY, BigDecimal("0.95"), setOf(OpinionBasis.NEWS), listOf("r"))
        val review = OpinionReview(listOf(ReviewChallenge.MOOD_AGAINST), emptyList(), BigDecimal("-0.10"), listOf("r"))
        val d = ctx.draft(UUID.randomUUID(), draft, 1000, now.plusSeconds(1))
        val r = ctx.review(UUID.randomUUID(), d.id, draft, review, 1000, now.plusSeconds(2))
        assertTrue(store.insert(d))
        assertTrue(store.insert(r))
        var finalId: UUID? = null
        if (withFinal) {
            val f =
                ctx.final(
                    UUID.randomUUID(),
                    r.id,
                    draft.copy(probability = BigDecimal("0.90")),
                    FinalInput(s, draft, review, null),
                    false,
                    1000,
                    now.plusSeconds(3),
                )
            assertTrue(store.insert(f))
            finalId = f.id
        }
        return Saved(trigger, oneShot.id, d.id, r.id, finalId)
    }

    private fun viewIds(ids: Collection<UUID>): Set<UUID> =
        jdbc
            .queryForList("select message_id from trading_opinion_v", UUID::class.java)
            .filterNotNull()
            .filter { it in ids }
            .toSet()

    @Test
    fun draftsAndReviewsAreNeverVisibleToTheEngine() {
        val saved = saveShadowPair()
        val all = listOf(saved.oneShotId, saved.draftId, saved.reviewId, saved.finalId!!)
        // 뷰에는 최종과 단계 없는 옛 의견만 나온다.
        assertEquals(setOf(saved.oneShotId, saved.finalId), viewIds(all))

        // 엔진의 읽기 어댑터 그대로 읽고, 엔진이 쓰는 것처럼 출고 규칙 파일의 모델·프롬프트 버전으로 거른다(RuleEvaluator와 같은 조건).
        assertEquals("opinion-v2", rules.opinion.promptVersion, "stage 1 keeps the engine pinned to the one-shot opinion")
        val read =
            ViewOpinionSource(jdbc).opinions(now.minus(Duration.ofHours(1)), now.plusSeconds(60)).filter {
                UUID.fromString(it.id) in
                    all
            }
        assertEquals(setOf(saved.oneShotId, saved.finalId), read.map { UUID.fromString(it.id) }.toSet())
        val engineUses = read.filter { it.modelId == rules.opinion.model && it.promptVersion == rules.opinion.promptVersion }
        assertEquals(listOf(saved.oneShotId), engineUses.map { UUID.fromString(it.id) })
        // 초안의 확률(0.95)이 더 높아도 엔진 쪽에는 나타나지 않는다.
        assertTrue(read.none { it.probability.compareTo(BigDecimal("0.95")) == 0 })
    }

    @Test
    fun oneFinalPerTriggerAndPromptVersionAndOneMessagePerStep() {
        val saved = saveShadowPair()
        val s = snapshot("005930")
        val other =
            DeliberationContext(
                UUID.randomUUID(),
                model,
                s,
                saved.trigger,
                listOf(saved.trigger),
                now,
                BigDecimal("0.6"),
                Duration.ofHours(6),
            )
        val draft = DeliberatedOpinion(OpinionAction.HOLD, BigDecimal("0.7"), setOf(OpinionBasis.CHART), emptyList())
        val review = OpinionReview(listOf(ReviewChallenge.NONE), emptyList(), BigDecimal.ZERO, emptyList())
        // 다시 한 협의의 초안은 넣을 수 있다(실패한 협의를 다시 하면 초안이 여러 개다).
        val d = other.draft(UUID.randomUUID(), draft, null, now.plusSeconds(10))
        assertTrue(store.insert(d))
        // 같은 협의의 같은 단계는 두 번 넣지 못한다.
        assertFalse(store.insert(other.draft(UUID.randomUUID(), draft, null, now.plusSeconds(11))))
        // 같은 묶음에 opinion-v3 최종은 하나뿐이다(DB 유일 인덱스로도 막힌다).
        val f = other.final(UUID.randomUUID(), d.id, draft, FinalInput(s, draft, review, null), true, null, now.plusSeconds(12))
        assertFalse(store.insert(f))
        assertFailsWith<Exception> {
            jdbc.update(
                """insert into agent_message (id, agent, model_id, prompt_version, market, symbol, trigger_cluster_id, label, probability,
                       threshold, withheld, late, payload, input_snapshot, input_hash, trigger_kind, created_at, deliberation_id, step)
                   values (?, 'TRADE_OPINION', ?, 'opinion-v3', 'KR', '005930', ?, 'buy', 0.5, 0.6, true, false, '{}'::jsonb, '{}'::jsonb,
                           ?, 'EVENT', now(), ?, 'FINAL')""",
                UUID.randomUUID(),
                model,
                saved.trigger,
                "0".repeat(64),
                UUID.randomUUID(),
            )
        }
        // 단계와 에이전트가 맞지 않으면 CHECK가 거절한다(검토 단계의 의견).
        assertFailsWith<Exception> {
            jdbc.update(
                """insert into agent_message (id, agent, model_id, prompt_version, market, symbol, trigger_cluster_id, label, probability,
                       threshold, withheld, late, payload, input_snapshot, input_hash, trigger_kind, created_at, deliberation_id, step)
                   values (?, 'TRADE_OPINION', ?, 'opinion-v3', 'KR', '005930', ?, 'buy', 0.5, 0.6, true, false, '{}'::jsonb, '{}'::jsonb,
                           ?, 'EVENT', now(), ?, 'REVIEW')""",
                UUID.randomUUID(),
                model,
                UUID.randomUUID(),
                "0".repeat(64),
                UUID.randomUUID(),
            )
        }
        // 협의 메시지도 넣기만 한다.
        assertFailsWith<Exception> { jdbc.update("update agent_message set probability = 0.1 where id = ?", saved.draftId) }
    }

    @Test
    fun theDeliberationQueueAndTheStepsAreReadBack() {
        val pendingOnly = saveShadowPair(symbol = "000660", withFinal = false)
        val done = saveShadowPair(symbol = "035420")
        val waiting = store.awaitingDeliberation(now.minus(Duration.ofMinutes(1)), "opinion-v2", "opinion-v3").map { it.id }
        assertTrue(pendingOnly.oneShotId in waiting)
        assertFalse(done.oneShotId in waiting)

        val steps = store.deliberation(store.byIds(listOf(done.draftId)).single().deliberationId!!)
        assertEquals(listOf(DeliberationStepView.DRAFT, DeliberationStepView.REVIEW, DeliberationStepView.FINAL), steps.map { it.step })
        val summary = store.deliberations(listOfNotNull(steps.first().deliberationId)).single()
        assertEquals(done.finalId, summary.finalMessageId)
        assertEquals(listOf("MOOD_AGAINST"), summary.challenges)
        // 한 번짜리 의견과 협의 단계가 같은 묶음으로 짝지어진다.
        assertEquals(4, store.byTriggerCluster(done.trigger).size)
        // 쉬는 시간은 한 번짜리 의견만 본다(협의 단계의 시각이 더 늦어도 같은 값).
        val last = store.latestOpinionAt(listOf(Market.KR to Symbol("035420")))[Market.KR to Symbol("035420")]
        assertEquals(now, last)
    }

    @Test
    fun attemptsAreCountedPerPromptVersion() {
        val ref = UUID.randomUUID().toString()

        fun reject(
            agent: AgentKind,
            version: String,
        ) = rejections.record(
            AgentRejection(
                UUID.randomUUID(),
                agent,
                model,
                version,
                Market.KR,
                Symbol("005930"),
                ref,
                null,
                RejectionReason.TIMEOUT,
                null,
                now,
            ),
        )
        reject(AgentKind.TRADE_OPINION, "opinion-v3")
        reject(AgentKind.OPINION_REVIEW, "review-v1")
        // 협의의 실패는 한 번짜리 의견의 다시 할 횟수를 쓰지 않는다.
        assertEquals(emptyMap(), rejections.attemptsFor(setOf("opinion-v2"), listOf(ref)))
        assertEquals(mapOf(ref to 2), rejections.attemptsFor(setOf("opinion-v3", "review-v1"), listOf(ref)))
    }
}
