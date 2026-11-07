package com.traid.judgment.command.domain

import java.util.UUID

interface JudgmentRepository {
    /** 주어진 기사들 가운데 이 모델·프롬프트 버전으로 이미 판정한 (기사, 대상) 쌍. */
    fun judgedPairs(
        articleIds: Collection<UUID>,
        modelId: String,
        promptVersion: String,
    ): Set<Pair<UUID, JudgmentTarget>>

    fun save(j: Judgment)
}
