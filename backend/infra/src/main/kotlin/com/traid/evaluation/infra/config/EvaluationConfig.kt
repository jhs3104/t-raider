package com.traid.evaluation.infra.config

import com.traid.agent.query.AgentScoringQuery
import com.traid.evaluation.command.application.EvaluateAgentMessagesService
import com.traid.evaluation.command.application.EvaluateChartJudgmentsService
import com.traid.evaluation.command.application.EvaluateJudgmentsService
import com.traid.evaluation.command.application.ModelCheckService
import com.traid.evaluation.command.domain.repository.AgentOutcomeRepository
import com.traid.evaluation.command.domain.repository.ArticleLabelRepository
import com.traid.evaluation.command.domain.repository.ChartOutcomeRepository
import com.traid.evaluation.command.domain.repository.OutcomeRepository
import com.traid.evaluation.infra.persistence.JdbcAgentAccuracyQuery
import com.traid.evaluation.infra.persistence.JdbcAgentOutcomeStore
import com.traid.evaluation.query.AgentAccuracyQuery
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.EventClusterQuery
import com.traid.support.config.TraidProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock

@Configuration
class EvaluationConfig {
    @Bean
    fun evaluateJudgmentsService(
        judgments: JudgmentQuery,
        market: MarketQuery,
        outcomes: OutcomeRepository,
        listed: ListedStockQuery,
        props: TraidProperties,
        clock: Clock,
    ) = EvaluateJudgmentsService(judgments, market, listed, outcomes, props.evaluation.lookback, clock)

    @Bean
    fun evaluateChartJudgmentsService(
        judgments: ChartJudgmentQuery,
        market: MarketQuery,
        outcomes: ChartOutcomeRepository,
        props: TraidProperties,
        clock: Clock,
    ) = EvaluateChartJudgmentsService(judgments, market, outcomes, props.evaluation.lookback, clock)

    @Bean
    fun agentOutcomeStore(jdbc: JdbcTemplate): AgentOutcomeRepository = JdbcAgentOutcomeStore(jdbc)

    /** 에이전트 메시지 채점 (ADR-0021 9절). agent는 AgentScoringQuery로만 읽는다. */
    @Bean
    fun evaluateAgentMessagesService(
        scoring: AgentScoringQuery,
        market: MarketQuery,
        listed: ListedStockQuery,
        outcomes: AgentOutcomeRepository,
        props: TraidProperties,
        clock: Clock,
    ) = EvaluateAgentMessagesService(scoring, market, listed, outcomes, props.evaluation.lookback, clock)

    @Bean
    fun agentAccuracyQuery(
        jdbc: JdbcTemplate,
        judgments: JudgmentQuery,
        scoring: AgentScoringQuery,
        clusters: EventClusterQuery,
        costs: org.springframework.beans.factory.ObjectProvider<com.traid.evaluation.query.ComparisonCosts>,
    ): AgentAccuracyQuery =
        JdbcAgentAccuracyQuery(
            jdbc,
            judgments,
            scoring,
            clusters,
            com.traid.evaluation.query
                .ComparisonCosts { (costs.ifAvailable ?: com.traid.evaluation.query.ComparisonCosts.DEFAULT).roundTripPct() },
        )

    @Bean
    fun modelCheckService(
        labels: ArticleLabelRepository,
        judgments: JudgmentQuery,
        articles: ArticleQuery,
        listed: ListedStockQuery,
        props: TraidProperties,
        clock: Clock,
    ) = ModelCheckService(labels, judgments, articles, listed, props.evaluation.modelCheckTargetPerMarket, clock)
}
