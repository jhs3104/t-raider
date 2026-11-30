package com.traid.news.command.domain.repository

import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterArticle
import com.traid.news.command.domain.vo.ClusterAssignment
import com.traid.news.command.domain.vo.ClusterTarget
import com.traid.news.command.domain.vo.OpenCluster
import java.time.Instant

/** 사건 묶음 저장소. 넣기만 한다. */
interface EventClusterRepository {
    /** 아직 이 알고리즘으로 묶지 않은 기사, (발행 시각, ID) 순서. [since] 뒤에 발행된 것만. */
    fun unclustered(
        since: Instant,
        limit: Int,
    ): List<Pair<ClusterArticle, List<ClusterTarget>>>

    /** 같은 대상·종류에서 마지막 구성원 발행이 [lastAfter] 이후인 묶음과 그 최근 구성원. */
    fun openClusters(
        target: ClusterTarget,
        kind: ArticleKind,
        lastAfter: Instant,
    ): List<OpenCluster>

    /** 한 기사의 배정을 한 트랜잭션으로 넣는다. 이미 있으면(다른 실행이 먼저 넣음) 아무것도 하지 않는다. */
    fun save(assignments: List<ClusterAssignment>)
}
