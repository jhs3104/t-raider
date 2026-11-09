package com.traid.judgment.infra

import com.traid.account.query.AccountQuery
import com.traid.judgment.command.application.CallBudget
import com.traid.judgment.command.application.CallCounterStore
import com.traid.judgment.command.application.JudgeArticlesService
import com.traid.judgment.command.domain.JudgmentRepository
import com.traid.judgment.command.domain.ThresholdPolicy
import com.traid.judgment.infra.fake.FakeDecisionModel
import com.traid.market.query.ListedStockQuery
import com.traid.news.query.ArticleQuery
import com.traid.support.config.TraidProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import java.time.Clock

@Configuration
class JudgmentConfig {
    @Bean
    @Profile("!fake")
    fun decisionModelRegistry(props: TraidProperties) = DecisionModelRegistry.from(props)

    @Bean
    @Profile("fake")
    fun fakeDecisionModelRegistry() =
        DecisionModelRegistry(listOf(FakeDecisionModel("fake"), FakeDecisionModel("fake-llm", withReason = true)))

    @Bean
    fun thresholdPolicy(
        props: TraidProperties,
        registry: DecisionModelRegistry,
    ) = ThresholdPolicy(props.judgment.threshold, registry.thresholds)

    @Bean
    fun callBudget(
        registry: DecisionModelRegistry,
        store: CallCounterStore,
    ) = CallBudget(registry.limits, store)

    @Bean
    fun judgeArticlesService(
        registry: DecisionModelRegistry,
        articles: ArticleQuery,
        judgments: JudgmentRepository,
        budget: CallBudget,
        account: AccountQuery,
        listed: ListedStockQuery,
        props: TraidProperties,
        clock: Clock,
    ) = JudgeArticlesService(
        registry.models,
        articles,
        judgments,
        budget,
        account,
        listed,
        props.judgment.lookback,
        props.judgment.lateAfter,
        clock,
    )
}
