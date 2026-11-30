package com.traid.agent.command.domain.vo

import java.time.Instant
import java.util.UUID

/**
 * agent 컨텍스트가 갖는 메시지 종류 (ADR-0021, 용어집 "에이전트"). `agent_message.agent`의 CHECK와 같다.
 * [OPINION_REVIEW]는 협의의 검토 에이전트다(ADR-0022). 반박과 되묻기 요청만 내고 사라고 말할 칸이 없다.
 */
enum class AgentKind { DISCLOSURE, MARKET_MOOD, TRADE_OPINION, OPINION_REVIEW }

/** 무엇이 이 메시지를 불렀나. */
enum class TriggerKind { EVENT, SCHEDULE, CATCH_UP }

/** 입력 링크의 종류. 링크는 ID로만 가리킨다(정해진 필드만 넘긴다). [REPLY_TO]는 협의에서 이 단계가 답한 이전 단계 메시지다(ADR-0022). */
enum class InputKind { ARTICLE, JUDGMENT, CLUSTER, TRIGGER_CLUSTER, MESSAGE, INDICATOR, REPLY_TO }

/** 입력 링크 한 줄. 지표는 `<indicator_id>@<observed_at ISO>`, 나머지는 UUID 문자열이다. */
data class AgentMessageInput(
    val kind: InputKind,
    val ref: String,
) {
    init {
        require(ref.isNotBlank() && ref.length <= 120) { "input ref" }
    }

    companion object {
        fun indicator(
            id: String,
            observedAt: Instant,
        ) = AgentMessageInput(InputKind.INDICATOR, "$id@$observedAt")

        fun of(
            kind: InputKind,
            id: UUID,
        ) = AgentMessageInput(kind, id.toString())
    }
}
