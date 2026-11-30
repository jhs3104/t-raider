package com.traid.news.command.domain.repository

import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.OpenCluster
import java.time.Instant

/** 넣기만 한다. */
interface EventClusterRepository {
    fun unclustered(
        since: Instant,
        limit: Int,
    ): List<Pair<ClusterArticle, List<ClusterTarget>>>

    fun openClusters(
        target: ClusterTarget,
        kind: ArticleKind,
        lastAfter: Instant,
    ): List<OpenCluster>

    /** 이미 있으면(다른 실행이 먼저 넣음) 아무것도 하지 않는다. */
    fun save(assignments: List<ClusterAssignment>)
}
