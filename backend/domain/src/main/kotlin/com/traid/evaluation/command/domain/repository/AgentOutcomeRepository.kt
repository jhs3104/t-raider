package com.traid.evaluation.command.domain.repository

import com.traid.evaluation.command.domain.entity.AgentOutcome
import com.traid.evaluation.command.domain.vo.ScoredVariant
import java.util.UUID

interface AgentOutcomeRepository {
    /** 이미 같은 (메시지, 변형, 지평)이 있으면 기존 줄을 고치지 않고 false를 돌려준다. */
    fun insert(outcome: AgentOutcome): Boolean

    fun scoredKeys(messageIds: Collection<UUID>): Set<Triple<UUID, ScoredVariant, Int>>
}
