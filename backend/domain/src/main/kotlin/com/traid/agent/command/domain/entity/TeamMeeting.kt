package com.traid.agent.command.domain.entity

import com.traid.agent.command.domain.vo.MeetingBudget
import com.traid.agent.command.domain.vo.MeetingEndReason
import com.traid.agent.command.domain.vo.MeetingPhase
import com.traid.agent.command.domain.vo.MeetingSlot
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.agent.command.domain.vo.PostFields
import com.traid.agent.command.domain.vo.PostStatus
import com.traid.agent.command.domain.vo.TeamAction
import com.traid.agent.command.domain.vo.TeamDecisionItem
import com.traid.agent.command.domain.vo.TeamDecisionStatus
import com.traid.agent.command.domain.vo.TeamRole
import com.traid.agent.command.domain.vo.TeamTool
import com.traid.agent.command.domain.vo.ToolCallOrigin
import com.traid.agent.command.domain.vo.ToolRequest
import com.traid.agent.command.domain.vo.ToolRequestRejection
import com.traid.agent.command.domain.vo.TriggerSkipReason
import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * 회의(ADR-0037 3절). 시작할 때 넣고, 끝은 [TeamMeetingEnd]로 따로 넣는다. 넣기만 하고 고치지 않는다.
 * 사건 회의([MeetingSlot.EVENT])만 [triggers]를 갖는다(ADR-0038 5절). 기다리는 동안 모인 사건이 모두 들어간다.
 */
data class TeamMeeting(
    val id: UUID,
    val market: Market,
    val sessionDate: LocalDate,
    val slot: MeetingSlot,
    val modelId: String,
    val budget: MeetingBudget,
    val agendaPool: List<Symbol>,
    val startedAt: Instant,
    val triggers: List<MeetingTrigger> = emptyList(),
) {
    init {
        require(modelId.isNotBlank() && modelId.length <= 100) { "modelId" }
        require((slot == MeetingSlot.EVENT) == triggers.isNotEmpty()) { "only an event meeting has triggers" }
        require(triggers.all { it.market == market && !it.observedAt.isAfter(startedAt) }) { "triggers" }
    }

    val firstTrigger: MeetingTrigger? get() = triggers.minWithOrNull(compareBy({ it.observedAt }, { it.inputRef }))

    /** 사건에서 회의 시작까지(ADR-0038 5절). 가장 이른 사건부터 잰다. */
    val triggerDelay: Duration? get() = firstTrigger?.let { Duration.between(it.observedAt, startedAt) }
}

/**
 * 회의 사건(ADR-0038 2절). [inputRef]는 사건 입력 ID다: 공시 판정(`disclosure:<메시지 ID>`), 사건 묶음(`cluster:<ID>`),
 * 가격·지수(`price:<종목>@<매매일>:<단계>`, `index:<지수>@<매매일>:<단계>`). 같은 입력은 한 번만 기록한다.
 * [values]는 사건을 정한 값(확률, 가격, 등락률 등)과 적용한 기준값이다.
 * [observedAt]은 사건을 본 때이고 사건에서 회의까지의 시간을 여기서 잰다. [occurredAt]은 오래됨(STALE)을 재는 사건 시각이다:
 * 공시는 공시가 나온 때이고, 나머지는 [observedAt]과 같다. 기록에는 [observedAt]만 열로 남는다(공시 시각은 [values]에 있다).
 * [holding]은 보유 종목 사건인지다(ADR-0041): 가격·지수 사건은 늘 그렇고, 공시·뉴스는 TEAM 보유 종목에 대한 것일 때다.
 * 공시·뉴스는 false로 만들고 [com.traid.agent.command.domain.service.EventMeetingService.plan]이 그때의 보유 종목으로 정한다.
 */
data class MeetingTrigger(
    val id: UUID,
    val market: Market,
    val kind: MeetingTriggerKind,
    val symbol: Symbol?,
    val indexId: String?,
    val inputRef: String,
    val values: Map<String, Any?>,
    val observedAt: Instant,
    val occurredAt: Instant = observedAt,
    val holding: Boolean,
) {
    init {
        require(
            holding || (kind != MeetingTriggerKind.PRICE_MOVE && kind != MeetingTriggerKind.INDEX_MOVE),
        ) { "a move is a holdings event" }
        require((kind == MeetingTriggerKind.INDEX_MOVE) == (symbol == null)) { "only an index move has no symbol" }
        require((kind == MeetingTriggerKind.INDEX_MOVE) == (indexId != null)) { "an index move has an index" }
        require(indexId == null || indexId.length in 1..20) { "index id" }
        require(inputRef.isNotBlank() && inputRef.length <= 200) { "input ref" }
    }

    /** 같은 대상 쉬는 시간(ADR-0038 3절)의 열쇠: 종목 코드나 지수 ID. */
    val subject: String get() = symbol?.value ?: indexId!!
}

/** 회의를 열지 못한 사건과 그 이유(ADR-0038 3절). 넣기만 한다. */
data class SkippedMeetingTrigger(
    val trigger: MeetingTrigger,
    val reason: TriggerSkipReason,
    val recordedAt: Instant,
)

/** 끝 줄이 없는 회의는 도중에 멈춘 것이다. */
data class TeamMeetingEnd(
    val meetingId: UUID,
    val endedAt: Instant,
    val reason: MeetingEndReason,
    val rounds: Int,
    val llmCalls: Int,
    val agenda: List<Symbol>,
) {
    val budgetExceeded: Boolean get() = reason.budgetExceeded
}

/**
 * 게시글(ADR-0037 4절). 버린 글도 이유와 함께 남긴다. 저장하면 고치지 않는다.
 * [inputRefs]는 이 글을 쓸 때 본 도구 호출 ID와 게시글 ID다. [checkVersion]은 이 글에 건 글 검사 규칙의 버전이다.
 */
data class MeetingPost(
    val id: UUID,
    val meetingId: UUID,
    val seq: Int,
    val role: TeamRole,
    val phase: MeetingPhase,
    val round: Int,
    val modelId: String,
    val promptVersion: String,
    val checkVersion: String,
    val status: PostStatus,
    val fields: PostFields?,
    val discardReason: String?,
    val rawExcerpt: String?,
    val inputRefs: List<String>,
    val inputHash: String,
    val latencyMs: Int?,
    val createdAt: Instant,
) {
    init {
        require(modelId.isNotBlank() && modelId.length <= 100) { "modelId" }
        require(promptVersion.isNotBlank()) { "promptVersion" }
        require(checkVersion.isNotBlank() && checkVersion.length <= 30) { "checkVersion" }
        when (status) {
            PostStatus.DISCARDED -> require(discardReason != null) { "a discarded post keeps its reason" }
            PostStatus.POSTED -> require(fields != null && discardReason == null && !fields.isPass) { "posted fields" }
            PostStatus.PASSED -> require(fields != null && discardReason == null && fields.isPass) { "passed fields" }
            PostStatus.SUPERSEDED -> require(fields != null && discardReason == null) { "superseded fields" }
        }
        require(rawExcerpt == null || rawExcerpt.length <= RAW_EXCERPT_MAX) { "raw excerpt" }
    }

    companion object {
        const val RAW_EXCERPT_MAX = 500

        fun excerpt(raw: String?): String? = raw?.take(RAW_EXCERPT_MAX)
    }
}

/**
 * 도구 호출 기록(ADR-0037 5절). 결과의 ID를 남기고, 나중에 바뀌는 값(장부, 지수, 글로벌 지표, 일봉 지표)은
 * 역할이 본 그대로 [resultSnapshot]에도 남긴다. 고치지 않는 기록(판정, 공시 판정, 기사)은 ID만 남긴다.
 * [origin]은 회의 처음의 기본 호출인지 역할의 요청으로 부른 것인지다(ADR-0039 4절).
 */
data class MeetingToolCall(
    val id: UUID,
    val meetingId: UUID,
    val role: TeamRole,
    val tool: TeamTool,
    val input: Map<String, Any?>,
    val resultIds: List<String>,
    val resultSnapshot: Any?,
    val failed: Boolean,
    val calledAt: Instant,
    val origin: ToolCallOrigin = ToolCallOrigin.BASE,
) {
    init {
        require(tool in TeamTool.allowedFor(role)) { "$role may not call $tool" }
    }
}

/**
 * 역할이 낸 도구 요청 하나의 기록(ADR-0039 4절). [postId]는 요청과 함께 낸 글이다. 넣기만 한다.
 * 실행했거나 앞 결과를 줬으면 [toolCallId]가 그 도구 호출이고([reused]면 앞 호출), 거절했으면 [rejection]이 이유다.
 */
data class MeetingToolRequest(
    val id: UUID,
    val meetingId: UUID,
    val postId: UUID,
    val seq: Int,
    val role: TeamRole,
    val request: ToolRequest,
    val toolCallId: UUID?,
    val reused: Boolean,
    val rejection: ToolRequestRejection?,
    val requestedAt: Instant,
) {
    init {
        require(seq >= 1) { "request seq" }
        require((toolCallId == null) == (rejection != null)) { "a request is either run or rejected" }
        require(!reused || toolCallId != null) { "a reused request points at the earlier call" }
        require(toolCallId == null || request.tool in TeamTool.allowedFor(role)) { "$role may not call ${request.tool}" }
    }
}

/**
 * 팀 결정(ADR-0037 6절). 스키마에 어긋나면 DISCARDED이고 [items]가 없다.
 * [budgetExceeded]면 [items]에 BUY가 없다(원래 출력은 [payload]에 남는다). 예산을 넘긴 회의와, 토론 라운드를 한 번도
 * 다 돌기 전에 TIME_RESERVE로 끝난 회의다(ADR-0040 변경 2026-12-06 검토).
 * [inputRefs]는 결정을 낼 때 본 도구 호출 ID와 게시글 ID다.
 */
data class TeamDecision(
    val id: UUID,
    val meetingId: UUID,
    val market: Market,
    val modelId: String,
    val promptVersion: String,
    val status: TeamDecisionStatus,
    val discardReason: String?,
    val budgetExceeded: Boolean,
    val validUntil: Instant,
    val items: List<TeamDecisionItem>,
    val payload: Map<String, Any?>,
    val inputRefs: List<String>,
    val rawExcerpt: String?,
    val inputHash: String,
    val latencyMs: Int?,
    val createdAt: Instant,
) {
    init {
        when (status) {
            TeamDecisionStatus.ACCEPTED -> require(discardReason == null) { "accepted decision" }
            TeamDecisionStatus.DISCARDED -> require(discardReason != null && items.isEmpty()) { "a discarded decision has no items" }
        }
        require(
            !budgetExceeded ||
                items.none {
                    it.action == TeamAction.BUY
                },
        ) { "no new buy when the budget ran out or time ran out before a full round" }
        require(items.all { it.market == market }) { "items are in the meeting's market" }
        require(items.map { it.symbol }.toSet().size == items.size) { "one item per symbol" }
        require(rawExcerpt == null || rawExcerpt.length <= MeetingPost.RAW_EXCERPT_MAX) { "raw excerpt" }
    }
}
