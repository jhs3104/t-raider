package com.traid.judgment.infra.config

import com.traid.account.query.AccountQuery
import com.traid.judgment.command.application.CallBudget
import com.traid.judgment.command.application.CallCounterStore
import com.traid.judgment.command.application.JudgeArticlesService
import com.traid.judgment.command.domain.repository.JudgmentRepository
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.infra.adapter.DecisionModelRegistry
import com.traid.judgment.infra.adapter.SpringJudgmentSavedPublisher
import com.traid.judgment.infra.fake.FakeDecisionModel
import com.traid.judgment.infra.persistence.JudgmentThresholdStore
import com.traid.judgment.infra.scheduler.JudgmentThresholdPublisher
import com.traid.market.query.ListedStockQuery
import com.traid.news.query.ArticleQuery
import com.traid.support.config.TraidProperties
import com.traid.support.ollama.LocalLlmGate
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock

@Configuration
class JudgmentConfig {
    @Bean
    @Profile("!fake")
    fun decisionModelRegistry(
        props: TraidProperties,
        gate: LocalLlmGate,
    ) = DecisionModelRegistry.from(props, gate = gate)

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
        thresholds: ThresholdPolicy,
        events: ApplicationEventPublisher,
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
        thresholds,
        SpringJudgmentSavedPublisher(events),
    )

    /** 시작할 때 기준값을 발행하고, 실패하면 [com.traid.judgment.infra.scheduler.JudgmentThresholdRetry]가 다시 시도한다. */
    @Bean
    fun judgmentThresholdPublisher(
        registry: DecisionModelRegistry,
        policy: ThresholdPolicy,
        jdbc: JdbcTemplate,
        clock: Clock,
    ) = JudgmentThresholdPublisher({ registry.models.map { it.modelId } }, policy, JudgmentThresholdStore(jdbc), clock)

    @Bean
    fun judgmentThresholdPublisherRunner(publisher: JudgmentThresholdPublisher) = publisher.runner()
}
