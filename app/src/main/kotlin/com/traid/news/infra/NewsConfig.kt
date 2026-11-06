package com.traid.news.infra

import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.CollectArticlesService
import com.traid.news.command.application.CollectionTargetProvider
import com.traid.news.command.domain.ArticleRepository
import com.traid.news.command.domain.CollectionStateRepository
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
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

    /** 실제 구현은 account 쪽 연결(Task 7)에서 온다. 그 전까지는 수집 대상이 없다. */
    @Bean
    @ConditionalOnMissingBean(CollectionTargetProvider::class)
    fun emptyCollectionTargetProvider() = CollectionTargetProvider { emptyList() }
}
