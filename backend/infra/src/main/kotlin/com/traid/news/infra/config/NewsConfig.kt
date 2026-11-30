package com.traid.news.infra.config

import com.traid.account.query.AccountQuery
import com.traid.market.query.ListedStockQuery
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.ClusterArticlesByEmbeddingUseCase
import com.traid.news.command.application.ClusterArticlesUseCase
import com.traid.news.command.application.CollectArticlesUseCase
import com.traid.news.command.application.CollectionTargetProvider
import com.traid.news.command.domain.repository.ArticleRepository
import com.traid.news.command.domain.repository.CollectionStateRepository
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.infra.adapter.AccountCollectionTargets
import com.traid.news.infra.file.NewsRelevance
import com.traid.news.infra.persistence.JdbcEventClusterRepository
import com.traid.news.infra.query.EmbeddingClusteringQueryAdapter
import com.traid.news.infra.query.JdbcEventClusterQuery
import com.traid.news.query.EmbeddingClusteringQuery
import com.traid.news.query.EventClusterQuery
import com.traid.support.config.TraidProperties
import com.traid.support.ollama.LocalLlmGate
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock

@Configuration
class NewsConfig {
    @Bean
    fun collectArticlesService(
        feeds: List<ArticleFeed>,
        targets: CollectionTargetProvider,
        articles: ArticleRepository,
        state: CollectionStateRepository,
        clock: Clock,
    ) = CollectArticlesUseCase(feeds, targets, articles, state, clock)

    @Bean
    fun eventClusterRepository(
        jdbc: JdbcTemplate,
        transactions: PlatformTransactionManager,
    ): EventClusterRepository = JdbcEventClusterRepository(jdbc, transactions)

    @Bean
    fun eventClusterQuery(jdbc: JdbcTemplate): EventClusterQuery = JdbcEventClusterQuery(jdbc)

    @Bean
    fun clusterArticlesService(
        clusters: EventClusterRepository,
        listed: ListedStockQuery,
        clock: Clock,
    ) = ClusterArticlesUseCase(clusters, { listed.names() }, clock)

    /** cluster-v2(ADR-0030) 1단계. Spring AI 객체는 빈으로 두지 않고 켤 수 있을 때 이 안에서 만든다. */
    @Bean
    fun embeddingClusteringProvider(
        props: TraidProperties,
        env: Environment,
        jdbc: JdbcTemplate,
        gate: LocalLlmGate,
        clusters: EventClusterRepository,
        listed: ListedStockQuery,
        clock: Clock,
    ) = EmbeddingClusteringProvider(
        fakeProfile = env.acceptsProfiles(Profiles.of("fake")),
        ollamaBaseUrl = props.ollama.baseUrl,
        embeddingModel = props.news.clustering.embeddingModel,
        jdbc = jdbc,
        gate = gate,
    ) { store -> ClusterArticlesByEmbeddingUseCase(clusters, store, { listed.names() }, clock) }

    @Bean
    fun embeddingClusteringQuery(provider: EmbeddingClusteringProvider): EmbeddingClusteringQuery =
        EmbeddingClusteringQueryAdapter(provider)

    @Bean
    fun newsRelevance(listed: ListedStockQuery) = NewsRelevance.load(names = { listed.names().mapKeys { it.key.value } })

    @Bean
    fun collectionTargetProvider(
        account: AccountQuery,
        listed: ListedStockQuery,
    ) = AccountCollectionTargets(account, listed)
}
