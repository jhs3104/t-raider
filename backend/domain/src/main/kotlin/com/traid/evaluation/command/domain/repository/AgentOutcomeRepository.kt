package com.traid.evaluation.command.domain.repository

import com.traid.evaluation.command.domain.entity.AgentOutcome
import com.traid.evaluation.command.domain.vo.ScoredVariant
import java.util.UUID

interface AgentOutcomeRepository {
    /** 넣었으면 true. 이미 같은 (메시지, 변형, 지평)이 있으면 false이고 기존 줄은 그대로다. */
    fun insert(outcome: AgentOutcome): Boolean

    /** 이 메시지들의 이미 채점한 (메시지, 변형, 지평). */
    fun scoredKeys(messageIds: Collection<UUID>): Set<Triple<UUID, ScoredVariant, Int>>
}
