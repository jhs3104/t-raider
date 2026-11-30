package com.traid.agent.command.application

import com.traid.news.query.EventClusterView
import java.util.UUID

/** ADR-0031 3절: 묶기 방식을 바꿀 때 그 전 방식이 이미 다룬 사건을 다시 부르지 않는다. */
internal object PriorClusterRule {
    fun priorClusterIds(clusters: Collection<EventClusterView>): List<UUID> = clusters.mapNotNull { it.priorCluster?.clusterId }

    fun skipAsOpinionTrigger(
        c: EventClusterView,
        consumedTriggers: Set<UUID>,
    ): Boolean {
        val prior = c.priorCluster ?: return false
        return prior.firstArticleWasRepeat || prior.clusterId in consumedTriggers
    }

    /** 같은 공시를 두 번 판정하지 않는 것은 첫 기사 ID로 막는다(AgentMessageRepository.assessedArticles). */
    fun skipAsDisclosure(c: EventClusterView): Boolean = c.priorCluster?.firstArticleWasRepeat == true

    fun sameEventAsTrigger(
        c: EventClusterView,
        triggerMembers: Set<UUID>,
    ): Boolean = c.firstArticleId in triggerMembers
}
