package com.traid.news.infra.config

import com.traid.account.query.AccountQuery
import com.traid.market.query.ListedStockQuery
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.ClusterArticlesService
import com.traid.news.command.application.CollectArticlesService
import com.traid.news.command.application.CollectionTargetProvider
import com.traid.news.command.domain.repository.ArticleRepository
import com.traid.news.command.domain.repository.CollectionStateRepository
import com.traid.news.command.domain.repository.EventClusterRepository
import com.traid.news.infra.adapter.AccountCollectionTargets
import com.traid.news.infra.file.NewsRelevance
import com.traid.news.infra.persistence.JdbcEventClusterQuery
import com.traid.news.infra.persistence.JdbcEventClusterRepository
import com.traid.news.query.EventClusterQuery
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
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
    ) = CollectArticlesService(feeds, targets, articles, state, clock)

    @Bean
    fun eventClusterRepository(
        jdbc: JdbcTemplate,
        transactions: PlatformTransactionManager,
    ): EventClusterRepository = JdbcEventClusterRepository(jdbc, transactions)

    @Bean
    fun eventClusterQuery(jdbc: JdbcTemplate): EventClusterQuery = JdbcEventClusterQuery(jdbc)

    /** 사건 묶기(ADR-0021 6절). 이름은 상장 종목 표에서 읽는다(제목에서 대상 이름을 뺀다). */
    @Bean
    fun clusterArticlesService(
        clusters: EventClusterRepository,
        listed: ListedStockQuery,
        clock: Clock,
    ) = ClusterArticlesService(clusters, { listed.names() }, clock)

    @Bean
    fun newsRelevance(listed: ListedStockQuery) = NewsRelevance.load(names = { listed.names().mapKeys { it.key.value } })

    @Bean
    fun collectionTargetProvider(
        account: AccountQuery,
        listed: ListedStockQuery,
    ) = AccountCollectionTargets(account, listed)
}
