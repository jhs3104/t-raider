package com.traid.agent.command.domain.vo

import java.time.Instant
import java.util.UUID

/** agent_message.agent의 CHECK와 같다. OPINION_REVIEW에는 사라고 말할 칸이 없다(ADR-0022). */
enum class AgentKind { DISCLOSURE, MARKET_MOOD, TRADE_OPINION, OPINION_REVIEW }

enum class TriggerKind { EVENT, SCHEDULE, CATCH_UP }

/** 링크는 ID로만 가리킨다. */
enum class InputKind { ARTICLE, JUDGMENT, CLUSTER, TRIGGER_CLUSTER, MESSAGE, INDICATOR, REPLY_TO }

/** 지표는 `<indicator_id>@<observed_at ISO>`, 나머지는 UUID 문자열이다. */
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
