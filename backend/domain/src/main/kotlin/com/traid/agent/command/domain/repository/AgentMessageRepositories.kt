package com.traid.agent.command.domain.repository

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.entity.AgentRejection
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 메시지 저장소. 메시지와 입력 링크는 한 트랜잭션으로 넣는다. 고치는 메서드는 없다. */
interface AgentMessageRepository {
    /** 넣었으면 true. 유일 인덱스에 걸리면(이미 같은 판단이 있음) false이고 아무것도 남지 않는다. */
    fun insert(message: AgentMessage): Boolean

    /** 이 기사들 가운데 이 모델·프롬프트 버전으로 공시 판정을 마친 것. */
    fun assessedArticles(
        articleIds: Collection<UUID>,
        modelId: String,
        promptVersion: String,
    ): Set<UUID>

    /** 이 기사들을 대상으로 한 공시 판정 전부(종목이 둘이면 종목마다), 오래된 것부터. */
    fun disclosuresFor(articleIds: Collection<UUID>): List<AgentMessage>

    fun mood(
        market: Market,
        sessionDate: LocalDate,
        promptVersion: String,
    ): AgentMessage?

    /** 그 시장의 가장 최근 분위기(저장 시각이 [asOf] 이하). */
    fun latestMood(
        market: Market,
        asOf: Instant,
    ): AgentMessage?

    /** 이미 의견이 소비한 묶음(`TRIGGER_CLUSTER` 링크가 있는 것). */
    fun consumedTriggerClusters(clusterIds: Collection<UUID>): Set<UUID>

    /** 종목마다 가장 최근 한 번짜리 의견(협의 단계가 아닌 것)의 저장 시각. 1단계 그림자의 협의는 쉬는 시간에 들지 않는다. */
    fun latestOpinionAt(targets: Collection<Pair<Market, Symbol>>): Map<Pair<Market, Symbol>, Instant>

    /**
     * 그림자 협의(ADR-0022 8절)를 기다리는 한 번짜리 의견: [since] 이후 저장된 [oneShotPromptVersion] 의견 가운데
     * 같은 부른 묶음에 [deliberationPromptVersion]의 최종이 아직 없는 것, 오래된 것부터.
     */
    fun awaitingDeliberation(
        since: Instant,
        oneShotPromptVersion: String,
        deliberationPromptVersion: String,
    ): List<AgentMessage>
}

interface AgentRejectionRepository {
    fun record(rejection: AgentRejection)

    /** 트리거마다 버린 횟수(다시 하는 횟수의 기준). */
    fun attempts(
        agent: AgentKind,
        triggerRefs: Collection<String>,
    ): Map<String, Int>

    /** 트리거마다 이 프롬프트 버전들로 버린 횟수(에이전트와 상관없이). 한 번짜리 의견과 협의가 서로의 횟수를 쓰지 않게 버전으로 나눈다. */
    fun attemptsFor(
        promptVersions: Collection<String>,
        triggerRefs: Collection<String>,
    ): Map<String, Int>

    /** 운영 기록이라 [before]보다 오래된 줄을 지운다. 지운 줄 수. */
    fun purgeOlderThan(before: Instant): Int
}
