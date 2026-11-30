package com.traid.support.web.controller

import com.traid.judgment.query.JudgmentQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.EmbeddingClusteringQuery
import com.traid.news.query.SourceTypeView
import com.traid.support.web.assembler.OverviewAssembler
import com.traid.support.web.dto.EmbeddingClusteringStatusDto
import com.traid.support.web.dto.GapDto
import com.traid.support.web.dto.ModelStatusDto
import com.traid.support.web.dto.StatusDto
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class StatusController(
    private val assembler: OverviewAssembler,
    private val articles: ArticleQuery,
    private val judgments: JudgmentQuery,
    private val embeddingClustering: EmbeddingClusteringQuery,
) {
    @GetMapping("/api/status")
    fun status() =
        StatusDto(
            sources = assembler.sources(),
            gaps =
                articles.recentGaps(GAP_LIMIT).map {
                    GapDto(it.source.displayName(), it.query, it.from, it.to, it.reason)
                },
            models = judgments.modelUsage().map { ModelStatusDto(it.modelId, it.enabled, it.callsThisMonth, it.limit) },
            embeddingClustering =
                embeddingClustering.status().let {
                    EmbeddingClusteringStatusDto(it.algorithmVersion, it.modelId, it.enabled, it.offReason?.name)
                },
        )

    private fun SourceTypeView.displayName() =
        when (this) {
            SourceTypeView.NAVER_NEWS -> "네이버 뉴스(종료)"
            SourceTypeView.KIS_NEWS_KR -> "한국투자증권 뉴스(국내)"
            SourceTypeView.KIS_NEWS_US -> "한국투자증권 뉴스(미국)"
            SourceTypeView.YONHAP_RSS -> "연합뉴스"
            SourceTypeView.DART -> "DART"
            SourceTypeView.EDGAR -> "SEC EDGAR"
        }

    private companion object {
        const val GAP_LIMIT = 20
    }
}
