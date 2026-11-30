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

/** agent_message는 트리거로 지울 수 없어서 테스트마다 새 ID를 쓴다. */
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
        assertEquals(setOf(saved.oneShotId, saved.finalId), viewIds(all))

        assertEquals("opinion-v2", rules.opinion.promptVersion, "stage 1 keeps the engine pinned to the one-shot opinion")
        val read =
            ViewOpinionSource(jdbc).opinions(now.minus(Duration.ofHours(1)), now.plusSeconds(60)).filter {
                UUID.fromString(it.id) in
                    all
            }
        assertEquals(setOf(saved.oneShotId, saved.finalId), read.map { UUID.fromString(it.id) }.toSet())
        val engineUses = read.filter { it.modelId == rules.opinion.model && it.promptVersion == rules.opinion.promptVersion }
        assertEquals(listOf(saved.oneShotId), engineUses.map { UUID.fromString(it.id) })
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
        val d = other.draft(UUID.randomUUID(), draft, null, now.plusSeconds(10))
        assertTrue(store.insert(d))
        assertFalse(store.insert(other.draft(UUID.randomUUID(), draft, null, now.plusSeconds(11))))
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
        assertEquals(4, store.byTriggerCluster(done.trigger).size)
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
        assertEquals(emptyMap(), rejections.attemptsFor(setOf("opinion-v2"), listOf(ref)))
        assertEquals(mapOf(ref to 2), rejections.attemptsFor(setOf("opinion-v3", "review-v1"), listOf(ref)))
    }
}
