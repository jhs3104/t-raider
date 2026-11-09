package com.traid.news.infra

import com.traid.account.query.AccountQuery
import com.traid.market.query.ListedStockQuery
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.CollectArticlesService
import com.traid.news.command.application.CollectionTargetProvider
import com.traid.news.command.domain.ArticleRepository
import com.traid.news.command.domain.CollectionStateRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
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
    fun collectionTargetProvider(
        account: AccountQuery,
        listed: ListedStockQuery,
    ) = AccountCollectionTargets(account, MarketKeywords.load(), listed)

    @Bean
    fun newsFilters() = NewsFilters.load()
}
