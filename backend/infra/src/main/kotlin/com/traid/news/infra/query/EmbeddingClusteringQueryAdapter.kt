package com.traid.news.infra.query

import com.traid.news.command.domain.service.EmbeddingClusterPolicyService
import com.traid.news.infra.config.EmbeddingClusteringProvider
import com.traid.news.query.EmbeddingClusteringQuery
import com.traid.news.query.EmbeddingClusteringStatusView

class EmbeddingClusteringQueryAdapter(
    private val provider: EmbeddingClusteringProvider,
) : EmbeddingClusteringQuery {
    override fun status(): EmbeddingClusteringStatusView {
        val reason = provider.offReason()
        return EmbeddingClusteringStatusView(EmbeddingClusterPolicyService.ALGORITHM_VERSION, provider.modelId, reason == null, reason)
    }
}
