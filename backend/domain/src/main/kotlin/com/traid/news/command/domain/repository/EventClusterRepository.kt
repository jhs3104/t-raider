package com.traid.news.command.domain.repository

import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.OpenCluster
import java.time.Instant
import java.util.UUID

/** 넣기만 한다. 묶기 방식(algorithm_version)마다 따로 읽는다. */
interface EventClusterRepository {
    fun unclustered(
        since: Instant,
        limit: Int,
        algorithmVersion: String,
    ): List<Pair<ClusterArticle, List<ClusterTarget>>>

    fun openClusters(
        target: ClusterTarget,
        kind: ArticleKind,
        lastAfter: Instant,
        algorithmVersion: String,
    ): List<OpenCluster>

    /** 기사 ID마다 그 대상에서 든 묶음 ID. 아직 묶이지 않은 기사는 빠진다. */
    fun clustersOf(
        articleIds: Collection<UUID>,
        target: ClusterTarget,
        algorithmVersion: String,
    ): Map<UUID, UUID>

    /** 이미 있으면(다른 실행이 먼저 넣음) 아무것도 하지 않는다. */
    fun save(assignments: List<ClusterAssignment>)
}
