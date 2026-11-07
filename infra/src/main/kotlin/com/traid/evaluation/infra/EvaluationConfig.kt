package com.traid.evaluation.infra

import com.traid.evaluation.command.application.EvaluateJudgmentsService
import com.traid.evaluation.command.domain.OutcomeRepository
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.MarketQuery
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
        props: TraidProperties,
        clock: Clock,
    ) = EvaluateJudgmentsService(judgments, market, outcomes, props.evaluation.lookback, clock)
}
