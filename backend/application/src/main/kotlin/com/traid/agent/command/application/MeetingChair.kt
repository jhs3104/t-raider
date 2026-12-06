package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.MeetingPost
import com.traid.agent.command.domain.entity.MeetingToolCall
import com.traid.agent.command.domain.entity.MeetingToolRequest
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
import com.traid.agent.command.domain.vo.ToolCallKey
import com.traid.agent.command.domain.vo.ToolCallOrigin
import com.traid.agent.command.domain.vo.ToolRequestRejection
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
    val toolRequestsRun: Int,
)

/**
 * 의장(ADR-0037 2·3절). 코드이고 의견을 내지 않는다. 브리핑 → 게시판 라운드 → 리스크 검토 → 결정 순서로 회의를 열고 닫는다.
 * 회의 처음에 역할마다 허용된 도구([TeamTool.allowed])를 한 번 불러 그 역할의 입력에만 넣는다. 역할은 글과 함께 도구를 더 요청할 수 있고,
 * 의장이 검사해 실행한 뒤 그 역할을 한 번 더 부른다(ADR-0039). 예산은 라운드와 시간뿐이다(ADR-0040).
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
    init {
        require(eventBudget.within(MeetingBudget.EVENT)) { "an event meeting budget looser than ADR-0038/0040" }
    }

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

    private data class Answer(
        val post: MeetingPost,
        val values: Map<String, Any?>?,
    )

    /** [saved]가 아니면 호출 줄이 없어서 요청 줄이나 다른 차례가 그 ID를 가리키지 않는다. */
    private data class ToolSeen(
        val callId: UUID,
        val result: ToolResult,
        val saved: Boolean,
    )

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
        val baseTools = mutableMapOf<TeamRole, List<ToolSeen>>()

        /** 같은 회의에서 같은 도구·같은 인자는 다시 부르지 않는다(ADR-0039 2절). 기본 호출과 요청으로 부른 것을 같이 둔다. */
        val toolCalls = linkedMapOf<ToolCallKey, ToolSeen>()
        var toolRequestsRun = 0

        fun elapsed(): Duration = Duration.between(started, clock.instant())

        fun run(): MeetingOutcome {
            meetings.insertMeeting(TeamMeeting(id, market, sessionDate, slot, llm.modelId, budget, pool, started, triggers))
            var end: MeetingEndReason? = null
            var round = 0
            var fullRounds = 0

            // 1. 브리핑: 서로의 글을 보지 않는다.
            var stockBriefing: MeetingPost? = null
            for (role in MeetingChairService.BRIEFERS) {
                end = MeetingChairService.beforeCall(budget, elapsed())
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
                    end = MeetingChairService.beforeCall(budget, elapsed())
                    if (end != null) break
                    val post = ask(role, MeetingPhase.ROUND, round, board.toList())
                    if (post.status == PostStatus.POSTED) {
                        newPosts++
                        board += post
                    }
                    if (role == TeamRole.TRADER && post.status != PostStatus.DISCARDED && post.fields!!.readyToDecide) ready = true
                }
                if (end == null) {
                    fullRounds++
                    end = MeetingChairService.afterRound(budget, round, ready, newPosts, elapsed())
                }
            }
            var reason = end!!

            var decision: TeamDecision? = null
            if (agendaNow.isNotEmpty()) {
                // 3. 리스크 검토
                if (MeetingChairService.closingCallAllowed(budget, elapsed())) {
                    val review = ask(TeamRole.RISK, MeetingPhase.RISK_REVIEW, round, board.toList())
                    if (review.status == PostStatus.POSTED) board += review
                }
                // 4. 결정
                val (decided, late) = decide(MeetingChairService.noNewBuy(reason, fullRounds))
                decision = decided
                reason = MeetingChairService.closingEnd(reason, late)
                save("decision") { meetings.insertDecision(decided) }
            }
            save("end") { meetings.insertEnd(TeamMeetingEnd(id, clock.instant(), reason, round, calls, agendaNow)) }
            return MeetingOutcome(
                id,
                reason,
                round,
                calls,
                board.size,
                discarded,
                decision?.status,
                decision?.items?.size ?: 0,
                toolRequestsRun,
            )
        }

        // 브리핑 글은 라운드부터 게시판에 오른다.
        private val boardPostsSoFar = mutableListOf<MeetingPost>()

        private fun known(): List<Symbol> = agenda ?: pool

        private fun runTool(
            role: TeamRole,
            key: ToolCallKey,
            origin: ToolCallOrigin,
        ): ToolSeen {
            val r = tools.run(key.tool, market, sessionDate, key.symbols, clock.instant())
            val callId = UUID.randomUUID()
            val saved =
                save("tool call") {
                    meetings.insertToolCall(
                        MeetingToolCall(callId, id, role, key.tool, r.input, r.resultIds, r.snapshot, r.failed, clock.instant(), origin),
                    )
                }
            return ToolSeen(callId, r, saved).also { if (saved) toolCalls.putIfAbsent(key, it) }
        }

        private fun toolsFor(role: TeamRole): List<ToolSeen> =
            baseTools.getOrPut(role) {
                TeamTool.allowedFor(role).map { tool -> runTool(role, ToolCallKey.of(tool, market, known()), ToolCallOrigin.BASE) }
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
                    "tools" to results.associate { (_, r) -> r.tool.name to toolData(r) },
                    "board" to visible.map(::boardEntry),
                )
            val refs = results.map { "tool:${it.callId}" } + visible.map { "post:${it.id}" }
            return user to refs
        }

        /** 역할의 입력(ADR-0039 1·3절). [requested]가 null이면 첫 부름이고, 아니면 요청한 도구의 결과를 넣어 다시 부른 것이다. */
        private fun roleInput(
            role: TeamRole,
            phase: MeetingPhase,
            round: Int,
            visible: List<MeetingPost>,
            requested: List<ToolSeen>?,
        ): Pair<Map<String, Any?>, List<String>> {
            val (base, refs) = userFor(role, phase, round, visible)
            val user =
                base +
                    mapOf(
                        "meeting" to (base["meeting"] as Map<*, *>) + ("followUp" to (requested != null)),
                        "requestableTools" to if (requested == null) TeamTool.allowedFor(role).map { it.name } else emptyList(),
                        "requestedTools" to
                            requested.orEmpty().map { (_, r) ->
                                mapOf("tool" to r.tool.name, "symbols" to r.input["symbols"], "result" to toolData(r))
                            },
                    )
            val toolRefs = refs.filter { it.startsWith("tool:") }
            val requestedRefs = requested.orEmpty().map { "tool:${it.callId}" }.filter { it !in toolRefs }
            return user to (toolRefs + requestedRefs + refs.filter { !it.startsWith("tool:") })
        }

        private fun toolData(r: ToolResult): Any? = if (r.failed) mapOf("failed" to true) else r.data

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

        /**
         * 역할의 차례 하나. 글에 도구 요청이 있으면 의장이 검사하고(ADR-0039 2절), 통과한 요청이 있으면 실행한 뒤 그 역할을 한 번 더 부른다.
         * 그때는 첫 글을 SUPERSEDED로 기록만 하고 다시 부른 글이 이 차례의 글이다. 다시 부른 출력의 요청은 실행하지 않고 FOLLOW_UP으로 남긴다.
         * 저장하지 못한 도구 호출은 SAVE_FAILED로 남기고 결과를 쓰지 않는다. 요청 줄을 넣지 못했거나 도구를 부르는 사이 남은 시간이
         * 결정 몫뿐이면 다시 부르지 않고 첫 글이 이 차례의 글이다(ADR-0039 변경 2026-12-06 검토).
         */
        fun ask(
            role: TeamRole,
            phase: MeetingPhase,
            round: Int,
            visible: List<MeetingPost>,
        ): MeetingPost {
            val prompt = TeamPrompts.forRole(role)
            val first = answer(role, prompt, phase, round, visible, null)
            val requests = first.values?.let(MeetingChairService::parseToolRequests).orEmpty()
            if (requests.isEmpty()) return keep(first.post, phase)

            val checks =
                MeetingChairService.checkToolRequests(
                    role,
                    requests,
                    market,
                    known(),
                    toolCalls.keys,
                    toolRequestsRun,
                    budget,
                    postDiscarded = first.post.status == PostStatus.DISCARDED,
                    followUpTime = MeetingChairService.discussionTimeLeft(budget, elapsed()),
                )
            val seen = mutableListOf<ToolSeen>()
            val rows =
                checks.mapIndexed { i, c ->
                    val call =
                        when {
                            c.rejection != null -> null
                            c.reuse -> toolCalls[c.key]
                            else -> runTool(role, c.key, ToolCallOrigin.REQUEST).also { toolRequestsRun++ }
                        }?.takeIf { it.saved }
                    call?.let { if (seen.none { s -> s.callId == it.callId }) seen += it }
                    MeetingToolRequest(
                        UUID.randomUUID(),
                        id,
                        first.post.id,
                        i + 1,
                        role,
                        c.request,
                        call?.callId,
                        c.reuse && call != null,
                        c.rejection ?: if (call == null) ToolRequestRejection.SAVE_FAILED else null,
                        clock.instant(),
                    )
                }
            val followUp = seen.isNotEmpty() && MeetingChairService.discussionTimeLeft(budget, elapsed())
            if (!followUp) return keep(first.post, phase, rows)
            val superseded = first.post.copy(status = PostStatus.SUPERSEDED)
            if (!save("post and tool requests") { meetings.insertPostWithToolRequests(superseded, rows) }) return keep(first.post, phase)

            val again = answer(role, prompt, phase, round, visible, seen)
            val ignored =
                again.values?.let(MeetingChairService::parseToolRequests).orEmpty().mapIndexed { i, r ->
                    val now = clock.instant()
                    MeetingToolRequest(
                        UUID.randomUUID(),
                        id,
                        again.post.id,
                        i + 1,
                        role,
                        r,
                        null,
                        false,
                        ToolRequestRejection.FOLLOW_UP,
                        now,
                    )
                }
            return keep(again.post, phase, ignored)
        }

        private fun answer(
            role: TeamRole,
            prompt: AgentPrompt,
            phase: MeetingPhase,
            round: Int,
            visible: List<MeetingPost>,
            requested: List<ToolSeen>?,
        ): Answer {
            val (user, refs) = roleInput(role, phase, round, visible, requested)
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
            val headlines = headlinesFor(role) + requested.orEmpty().flatMap { it.result.headlineTexts }
            return when (reply) {
                is LlmReply.Failed -> Answer(post(PostStatus.DISCARDED, null, reply.reason.wire, null), null)
                is LlmReply.Answered ->
                    when (val v = prompt.schema.validate(reply.parsed)) {
                        is Validation.Invalid -> Answer(post(PostStatus.DISCARDED, null, v.reason.wire, reply.raw), null)
                        is Validation.Valid ->
                            when (val p = MeetingChairService.parsePost(v.values, known(), headlines)) {
                                is MeetingChairService.PostParse.Discard ->
                                    Answer(post(PostStatus.DISCARDED, null, p.reason, reply.raw), v.values)
                                is MeetingChairService.PostParse.Ok ->
                                    Answer(
                                        post(if (p.fields.isPass) PostStatus.PASSED else PostStatus.POSTED, p.fields, null, null),
                                        v.values,
                                    )
                            }
                    }
            }
        }

        /** 글을 저장한다. [requests]와 같이 넣지 못하면 글만 넣는다. 저장하지 못한 글은 버린 글로 본다. */
        private fun keep(
            result: MeetingPost,
            phase: MeetingPhase,
            requests: List<MeetingToolRequest> = emptyList(),
        ): MeetingPost {
            if (result.status == PostStatus.DISCARDED) discarded++
            val saved =
                (requests.isNotEmpty() && save("post and tool requests") { meetings.insertPostWithToolRequests(result, requests) }) ||
                    save("post") { meetings.insertPost(result) }
            if (!saved) {
                if (result.status != PostStatus.DISCARDED) discarded++
                return result.copy(status = PostStatus.DISCARDED, fields = null, discardReason = RejectionReason.SAVE_FAILED.wire)
            }
            if (phase == MeetingPhase.BRIEFING && result.status == PostStatus.POSTED) boardPostsSoFar += result
            return result
        }

        private fun headlinesFor(role: TeamRole): List<String> = toolsFor(role).flatMap { it.result.headlineTexts }

        /**
         * [noBuy]는 토론이 끝난 이유로 새 매수를 빼는지다([MeetingChairService.noNewBuy]). 결정 응답을 받은 뒤 시간이 다했어도 BUY를 뺀다.
         * 둘째 값은 결정을 시간 안에 받지 못했는지이고, 회의 끝 이유([MeetingChairService.closingEnd])를 정한다.
         */
        private fun decide(noBuy: Boolean): Pair<TeamDecision, Boolean> {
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
            if (!MeetingChairService.closingCallAllowed(budget, elapsed())) {
                return decision(TeamDecisionStatus.DISCARDED, TeamDecisionDiscard.BUDGET, true, emptyList(), emptyMap(), null, null) to true
            }
            val reply = chat(prompt, user)
            val late = elapsed() >= budget.maxDuration
            val budgetExceeded = noBuy || late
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
            } to late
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
