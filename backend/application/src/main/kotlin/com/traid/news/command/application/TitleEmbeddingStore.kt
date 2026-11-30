package com.traid.news.command.application

import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.ClusterTarget
import java.time.Instant
import java.util.UUID

/** (기사, 대상)마다 정규화한 제목 하나. */
data class TitleEmbeddingEntry(
    val articleId: UUID,
    val target: ClusterTarget,
    val kind: ArticleKind,
    val publishedAt: Instant,
    val text: String,
)

data class TitleEmbeddingMatch(
    val articleId: UUID,
    val similarity: Double,
)

/** cluster-v2(ADR-0030)의 제목 임베딩 저장소. 구현은 임베딩 모델을 부르므로 느리고 실패할 수 있다. */
interface TitleEmbeddingStore {
    /** 같은 (기사, 대상)을 다시 넣어도 하나로 남는다. */
    fun add(entries: List<TitleEmbeddingEntry>)

    /** 같은 대상·종류이고 publishedSince 이후에 발행된 것 가운데 가까운 순서로 limit개. 유사도는 코사인이다. */
    fun nearest(
        entry: TitleEmbeddingEntry,
        publishedSince: Instant,
        limit: Int,
    ): List<TitleEmbeddingMatch>
}
