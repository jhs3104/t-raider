package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.MeetingTrigger
import com.traid.agent.command.domain.entity.TeamDecision
import com.traid.agent.command.domain.entity.TeamMeeting
import com.traid.agent.command.domain.entity.TeamMeetingEnd
import com.traid.agent.command.domain.repository.TeamMeetingRepository
import com.traid.agent.command.domain.service.MeetingChairService
import com.traid.agent.command.domain.service.MeetingPostCheckService
import com.traid.agent.command.domain.service.TeamMeetingScheduleService
import com.traid.agent.command.domain.vo.AgentPrompt
import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingEndReason
import com.traid.agent.command.domain.vo.MeetingPhase
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.PostFields
import com.traid.agent.command.domain.vo.PostStatus
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.SymbolStance
import com.traid.agent.command.domain.vo.TeamDecisionDiscard
import com.traid.agent.command.domain.vo.TeamDecisionItem
import com.traid.agent.command.domain.vo.TeamDecisionStatus
import com.traid.agent.command.domain.vo.TeamPrompts
import com.traid.agent.command.domain.vo.TeamRole
import com.traid.agent.command.domain.vo.TeamTool
import com.traid.agent.command.domain.vo.Validation
import com.traid.common.CanonicalJson
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.sha256Hex
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class MeetingOutcome(
    val meetingId: UUID,
    val end: MeetingEndReason,
    val rounds: Int,
    val llmCalls: Int,
    val posted: Int,
    val discarded: Int,
    val decision: TeamDecisionStatus?,
    val decisionItems: Int,
)

/**
 * 의장(ADR-0037 2·3절). 코드이고 의견을 내지 않는다. 브리핑 → 게시판 라운드 → 리스크 검토 → 결정 순서로 회의를 열고 닫는다.
 * 역할은 도구를 직접 부르지 않는다: 의장이 역할마다 허용된 도구([TeamTool.allowed])를 불러 그 결과를 그 역할의 입력에만 넣는다.
 * 결정은 저장만 한다. 엔진은 계약 뷰 trading_team_decision_v로 읽는다(ADR-0037 3단계).
 * 사건 회의([holdEvent], ADR-0038)는 예산이 [eventBudget]이고 의제가 TEAM 보유 종목과 사건 종목으로 정해져 있다. 진행 순서는 같다.
 */
class MeetingChair(
    private val llm: AgentLlm,
    private val tools: TeamMeetingTools,
    private val meetings: TeamMeetingRepository,
    private val clock: Clock,
    private val budget: MeetingBudget,
    private val eventBudget: MeetingBudget = MeetingBudget.EVENT,
    private val isTradingDay: (Market, LocalDate) -> Boolean,
) {
    private val log = LoggerFactory.getLogger(MeetingChair::class.java)

    fun hold(
        market: Market,
        sessionDate: LocalDate,
        slot: MeetingSlot,
        holdings: List<Symbol>,
        pool: List<Symbol>,
    ): MeetingOutcome {
        require(slot != MeetingSlot.EVENT) { "an event meeting is held with holdEvent" }
        return MeetingRun(market, sessionDate, slot, holdings, (holdings + pool).distinct(), emptyList()).run()
    }

    fun holdEvent(
        market: Market,
        sessionDate: LocalDate,
        holdings: List<Symbol>,
        triggers: List<MeetingTrigger>,
    ): MeetingOutcome {
        val agenda = MeetingChairService.eventAgenda(holdings, triggers.mapNotNull { it.symbol })
        return MeetingRun(market, sessionDate, MeetingSlot.EVENT, holdings, agenda, triggers).run()
    }

    private inner class MeetingRun(
        val market: Market,
        val sessionDate: LocalDate,
        val slot: MeetingSlot,
        val holdings: List<Symbol>,
        val pool: List<Symbol>,
        val triggers: List<MeetingTrigger>,
    ) {
        val budget: MeetingBudget = if (slot == MeetingSlot.EVENT) eventBudget else this@MeetingChair.budget
        val id: UUID = UUID.randomUUID()
        val started: Instant = clock.instant()
        var calls = 0
        var seq = 0
        var agenda: List<Symbol>? = null
        val board = mutableListOf<MeetingPost>()
        var discarded = 0
        val toolResults = mutableMapOf<TeamRole, List<Pair<UUID, ToolResult>>>()

        fun elapsed(): Duration = Duration.between(started, clock.instant())

        fun run(): MeetingOutcome {
            meetings.insertMeeting(TeamMeeting(id, market, sessionDate, slot, llm.modelId, budget, pool, started, triggers))
            var end: MeetingEndReason? = null
            var round = 0

            // 1. 브리핑: 서로의 글을 보지 않는다.
            var stockBriefing: MeetingPost? = null
            for (role in MeetingChairService.BRIEFERS) {
                end = MeetingChairService.beforeCall(budget, calls, elapsed())
                if (end != null) break
                val post = ask(role, MeetingPhase.BRIEFING, 0, emptyList())
                if (role == TeamRole.STOCK_ANALYST) stockBriefing = post
            }
            board += boardPostsSoFar
            val agendaNow =
                if (slot == MeetingSlot.EVENT) {
                    pool
                } else {
                    MeetingChairService.agenda(holdings, pool, stockBriefing?.takeIf { it.status == PostStatus.POSTED }?.fields)
                }
            agenda = agendaNow
            if (agendaNow.isEmpty() && end == null) end = MeetingEndReason.QUIET_ROUND

            // 2. 게시판 라운드: 라운드마다 역할당 글 하나까지.
            while (end == null) {
                round++
                var newPosts = 0
                var ready = false
                for (role in MeetingChairService.ROUND_ORDER) {
                    end = MeetingChairService.beforeCall(budget, calls, elapsed())
                    if (end != null) break
                    val post = ask(role, MeetingPhase.ROUND, round, board.toList())
                    if (post.status == PostStatus.POSTED) {
                        newPosts++
                        board += post
                    }
                    if (role == TeamRole.TRADER && post.status != PostStatus.DISCARDED && post.fields!!.readyToDecide) ready = true
                }
                if (end == null) end = MeetingChairService.afterRound(budget, round, ready, newPosts, elapsed())
            }
            var reason = end!!

            var decision: TeamDecision? = null
            if (agendaNow.isNotEmpty()) {
                // 3. 리스크 검토
                if (MeetingChairService.closingCallAllowed(budget, calls, elapsed())) {
                    val review = ask(TeamRole.RISK, MeetingPhase.RISK_REVIEW, round, board.toList())
                    if (review.status == PostStatus.POSTED) board += review
                }
                // 4. 결정
                decision = decide(reason.budgetExceeded)
                reason = MeetingChairService.closingEnd(reason, decision.budgetExceeded)
                save("decision") { meetings.insertDecision(decision) }
            }
            save("end") { meetings.insertEnd(TeamMeetingEnd(id, clock.instant(), reason, round, calls, agendaNow)) }
            return MeetingOutcome(id, reason, round, calls, board.size, discarded, decision?.status, decision?.items?.size ?: 0)
        }

        // 브리핑 글은 라운드부터 게시판에 오른다.
        private val boardPostsSoFar = mutableListOf<MeetingPost>()

        private fun known(): List<Symbol> = agenda ?: pool

        private fun toolsFor(role: TeamRole): List<Pair<UUID, ToolResult>> =
            toolResults.getOrPut(role) {
                TeamTool.allowedFor(role).map { tool ->
                    val r = tools.run(tool, market, sessionDate, known(), clock.instant())
                    val callId = UUID.randomUUID()
                    save("tool call") {
                        meetings.insertToolCall(
                            MeetingToolCall(callId, id, role, tool, r.input, r.resultIds, r.snapshot, r.failed, clock.instant()),
                        )
                    }
                    callId to r
                }
            }

        private fun meetingFacts(
            phase: MeetingPhase?,
            round: Int,
            role: TeamRole,
        ): Map<String, Any?> =
            mapOf(
                "market" to market.name,
                "slot" to slot.name,
                "sessionDate" to sessionDate,
                "asOf" to clock.instant(),
                "phase" to (phase?.name ?: "DECISION"),
                "round" to round,
                "maxRounds" to budget.maxRounds,
                "you" to role.name,
            )

        private fun userFor(
            role: TeamRole,
            phase: MeetingPhase?,
            round: Int,
            visible: List<MeetingPost>,
        ): Pair<Map<String, Any?>, List<String>> {
            val results = toolsFor(role)
            val user =
                mapOf(
                    "meeting" to meetingFacts(phase, round, role),
                    "agenda" to known().map { mapOf("symbol" to it.value, "held" to (it in holdings)) },
                    "tools" to results.associate { (_, r) -> r.tool.name to if (r.failed) mapOf("failed" to true) else r.data },
                    "board" to visible.map(::boardEntry),
                )
            val refs = results.map { "tool:${it.first}" } + visible.map { "post:${it.id}" }
            return user to refs
        }

        private fun boardEntry(p: MeetingPost): Map<String, Any?> {
            val f = p.fields!!
            return mapOf(
                "postId" to p.id,
                "role" to p.role.name,
                "phase" to p.phase.name,
                "round" to p.round,
                "text" to f.text,
                "stances" to f.stances.map(::stanceEntry),
                "reasonCodes" to f.reasonCodes.map { it.name },
                "to" to if (f.to.isEmpty()) listOf(TeamPrompts.TO_ALL) else f.to.map { it.name },
            )
        }

        private fun stanceEntry(s: SymbolStance): Map<String, Any?> =
            mapOf("symbol" to s.symbol.value, "stance" to s.stance.name, "confidence" to s.confidence)

        private fun chat(
            prompt: AgentPrompt,
            user: Map<String, Any?>,
        ): LlmReply {
            calls++
            return try {
                llm.chat(LlmRequest(AgentWork.TEAM_MEETING, prompt.system, user, prompt.schema.format()))
            } catch (e: Exception) {
                LlmReply.Failed(RejectionReason.UNREACHABLE, 0)
            }
        }

        fun ask(
            role: TeamRole,
            phase: MeetingPhase,
            round: Int,
            visible: List<MeetingPost>,
        ): MeetingPost {
            val prompt = TeamPrompts.forRole(role)
            val (user, refs) = userFor(role, phase, round, visible)
            val hash = sha256Hex(CanonicalJson.write(user))
            val reply = chat(prompt, user)

            fun post(
                status: PostStatus,
                fields: PostFields?,
                reason: String?,
                raw: String?,
            ) = MeetingPost(
                UUID.randomUUID(),
                id,
                ++seq,
                role,
                phase,
                round,
                llm.modelId,
                prompt.version,
                MeetingPostCheckService.VERSION,
                status,
                fields,
                reason,
                MeetingPost.excerpt(raw),
                refs,
                hash,
                reply.latencyMs,
                clock.instant(),
            )
            val result =
                when (reply) {
                    is LlmReply.Failed -> post(PostStatus.DISCARDED, null, reply.reason.wire, null)
                    is LlmReply.Answered ->
                        when (val v = prompt.schema.validate(reply.parsed)) {
                            is Validation.Invalid -> post(PostStatus.DISCARDED, null, v.reason.wire, reply.raw)
                            is Validation.Valid ->
                                when (val p = MeetingChairService.parsePost(v.values, known(), headlinesFor(role))) {
                                    is MeetingChairService.PostParse.Discard -> post(PostStatus.DISCARDED, null, p.reason, reply.raw)
                                    is MeetingChairService.PostParse.Ok ->
                                        post(if (p.fields.isPass) PostStatus.PASSED else PostStatus.POSTED, p.fields, null, null)
                                }
                        }
                }
            if (result.status == PostStatus.DISCARDED) discarded++
            if (!save("post") { meetings.insertPost(result) }) {
                if (result.status != PostStatus.DISCARDED) discarded++
                return result.copy(status = PostStatus.DISCARDED, fields = null, discardReason = RejectionReason.SAVE_FAILED.wire)
            }
            if (phase == MeetingPhase.BRIEFING && result.status == PostStatus.POSTED) boardPostsSoFar += result
            return result
        }

        private fun headlinesFor(role: TeamRole): List<String> = toolsFor(role).flatMap { it.second.headlineTexts }

        /**
         * [roundsExceeded]는 라운드가 예산을 넘겨 끝났는지다. 결정 응답을 받은 뒤 시간이 다했어도 예산 초과로 보고 BUY를 뺀다.
         * 돌려준 결정의 budgetExceeded가 회의 끝 이유([MeetingChairService.closingEnd])를 정한다.
         */
        private fun decide(roundsExceeded: Boolean): TeamDecision {
            val prompt = TeamPrompts.DECISION_PROMPT
            val (user, refs) = userFor(TeamRole.TRADER, null, 0, board.toList())
            val hash = sha256Hex(CanonicalJson.write(user))
            val now = clock.instant()
            val validUntil =
                if (slot == MeetingSlot.EVENT) {
                    TeamMeetingScheduleService.eventValidUntil(market, now) { isTradingDay(market, it) }
                } else {
                    TeamMeetingScheduleService.nextAfter(market, now) { isTradingDay(market, it) }
                }

            fun decision(
                status: TeamDecisionStatus,
                reason: String?,
                budgetExceeded: Boolean,
                items: List<TeamDecisionItem>,
                payload: Map<String, Any?>,
                raw: String?,
                latency: Int?,
            ) = TeamDecision(
                UUID.randomUUID(),
                id,
                market,
                llm.modelId,
                prompt.version,
                status,
                reason,
                budgetExceeded,
                validUntil,
                items,
                payload,
                refs,
                MeetingPost.excerpt(raw),
                hash,
                latency,
                clock.instant(),
            )
            if (!MeetingChairService.closingCallAllowed(budget, calls, elapsed())) {
                return decision(TeamDecisionStatus.DISCARDED, TeamDecisionDiscard.BUDGET, true, emptyList(), emptyMap(), null, null)
            }
            val reply = chat(prompt, user)
            val budgetExceeded = roundsExceeded || elapsed() >= budget.maxDuration
            return when (reply) {
                is LlmReply.Failed ->
                    decision(
                        TeamDecisionStatus.DISCARDED,
                        reply.reason.wire,
                        budgetExceeded,
                        emptyList(),
                        emptyMap(),
                        null,
                        reply.latencyMs,
                    )
                is LlmReply.Answered ->
                    when (val v = prompt.schema.validate(reply.parsed)) {
                        is Validation.Invalid ->
                            decision(
                                TeamDecisionStatus.DISCARDED,
                                v.reason.wire,
                                budgetExceeded,
                                emptyList(),
                                emptyMap(),
                                reply.raw,
                                reply.latencyMs,
                            )
                        is Validation.Valid ->
                            when (val d = MeetingChairService.parseDecision(v.values, market, agenda.orEmpty(), budgetExceeded)) {
                                is MeetingChairService.DecisionParse.Discard ->
                                    decision(
                                        TeamDecisionStatus.DISCARDED,
                                        d.reason,
                                        budgetExceeded,
                                        emptyList(),
                                        emptyMap(),
                                        reply.raw,
                                        reply.latencyMs,
                                    )
                                is MeetingChairService.DecisionParse.Ok ->
                                    decision(TeamDecisionStatus.ACCEPTED, null, budgetExceeded, d.items, v.values, null, reply.latencyMs)
                            }
                    }
            }
        }

        private fun save(
            what: String,
            block: () -> Unit,
        ): Boolean =
            try {
                block()
                true
            } catch (e: Exception) {
                log.warn("team meeting {} could not save its {}: {}", id, what, e.javaClass.simpleName)
                false
            }
    }
}
