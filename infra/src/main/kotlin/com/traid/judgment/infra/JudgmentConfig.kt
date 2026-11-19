package com.traid.judgment.infra

import com.traid.account.query.AccountQuery
import com.traid.judgment.command.application.CallBudget
import com.traid.judgment.command.application.CallCounterStore
import com.traid.judgment.command.application.JudgeArticlesService
import com.traid.judgment.command.domain.JudgmentRepository
import com.traid.judgment.command.domain.ThresholdPolicy
import com.traid.judgment.infra.fake.FakeDecisionModel
import com.traid.judgment.infra.persistence.JudgmentThresholdStore
import com.traid.market.query.ListedStockQuery
import com.traid.news.query.ArticleQuery
import com.traid.support.config.TraidProperties
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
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
        thresholds: ThresholdPolicy,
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
    )

    /**
     * 모델마다 지금 적용하는 기준값을 시작할 때 한 번 DB에 남긴다. 매매 엔진은 설정 파일이 아니라 이 값(과 판정에 저장된 기준값)만 본다.
     * 실패해도 앱은 뜬다.
     */
    @Bean
    fun judgmentThresholdPublisher(
        registry: DecisionModelRegistry,
        policy: ThresholdPolicy,
        jdbc: JdbcTemplate,
        clock: Clock,
    ) = ApplicationRunner {
        runCatching {
            JudgmentThresholdStore(
                jdbc,
            ).publish(registry.models.associate { it.modelId to policy.thresholdFor(it.modelId) }, clock.instant())
        }.onFailure {
            LoggerFactory.getLogger(JudgmentConfig::class.java).warn("could not publish judgment thresholds: {}", it.javaClass.simpleName)
        }
    }
}
