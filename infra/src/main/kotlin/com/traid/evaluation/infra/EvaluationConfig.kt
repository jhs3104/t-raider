package com.traid.evaluation.infra

import com.traid.evaluation.command.application.EvaluateChartJudgmentsService
import com.traid.evaluation.command.application.EvaluateJudgmentsService
import com.traid.evaluation.command.application.ModelCheckService
import com.traid.evaluation.command.domain.ArticleLabelRepository
import com.traid.evaluation.command.domain.ChartOutcomeRepository
import com.traid.evaluation.command.domain.OutcomeRepository
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleQuery
import com.traid.support.config.TraidProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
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
    fun modelCheckService(
        labels: ArticleLabelRepository,
        judgments: JudgmentQuery,
        articles: ArticleQuery,
        listed: ListedStockQuery,
        props: TraidProperties,
        clock: Clock,
    ) = ModelCheckService(labels, judgments, articles, listed, props.evaluation.modelCheckTargetPerMarket, clock)
}
