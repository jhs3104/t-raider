package com.traid.agent.command.domain.repository

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.entity.AgentRejection
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 메시지와 입력 링크는 한 트랜잭션으로 넣는다. 고치는 메서드는 없다. */
interface AgentMessageRepository {
    /** 유일 인덱스에 걸리면(이미 같은 판단이 있음) false이고 아무것도 남지 않는다. */
    fun insert(message: AgentMessage): Boolean

    fun assessedArticles(
        articleIds: Collection<UUID>,
        modelId: String,
        promptVersion: String,
    ): Set<UUID>

    fun disclosuresFor(articleIds: Collection<UUID>): List<AgentMessage>

    /** [since] 뒤에 저장한 공시 판정. 사건 회의(ADR-0038)의 재료다. */
    fun disclosuresSince(since: Instant): List<AgentMessage>

    fun mood(
        market: Market,
        sessionDate: LocalDate,
        promptVersion: String,
    ): AgentMessage?

    fun latestMood(
        market: Market,
        asOf: Instant,
    ): AgentMessage?

    fun consumedTriggerClusters(clusterIds: Collection<UUID>): Set<UUID>

    /** 한 번짜리 의견만 본다. 1단계 그림자의 협의는 쉬는 시간에 들지 않는다. */
    fun latestOpinionAt(targets: Collection<Pair<Market, Symbol>>): Map<Pair<Market, Symbol>, Instant>

    /** 그림자 협의(ADR-0022 8절)를 기다리는 한 번짜리 의견. */
    fun awaitingDeliberation(
        since: Instant,
        oneShotPromptVersion: String,
        deliberationPromptVersion: String,
    ): List<AgentMessage>
}

interface AgentRejectionRepository {
    fun record(rejection: AgentRejection)

    fun attempts(
        agent: AgentKind,
        triggerRefs: Collection<String>,
    ): Map<String, Int>

    /** 한 번짜리 의견과 협의가 서로의 횟수를 쓰지 않게 프롬프트 버전으로 나눈다. */
    fun attemptsFor(
        promptVersions: Collection<String>,
        triggerRefs: Collection<String>,
    ): Map<String, Int>

    /** 운영 기록이라 오래된 줄을 지운다. */
    fun purgeOlderThan(before: Instant): Int
}
