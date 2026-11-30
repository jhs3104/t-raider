package com.traid.judgment.infra.config

import com.traid.account.query.AccountQuery
import com.traid.account.query.ChartDrawingQuery
import com.traid.common.Market
import com.traid.judgment.command.application.ChartJudgmentModel
import com.traid.judgment.command.application.JsonWriter
import com.traid.judgment.command.application.JudgeChartUseCase
import com.traid.judgment.command.domain.repository.ChartJudgmentRepository
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.infra.client.OllamaChartJudgmentModel
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.ollama.LocalLlmGate
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

@Configuration
class ChartJudgmentConfig {
    @Bean
    fun chartJudgmentModel(
        props: TraidProperties,
        gate: LocalLlmGate,
    ): ChartJudgmentModel = OllamaChartJudgmentModel(props.ollama.baseUrl, props.ollama.model, gate = gate)

    @Bean
    fun judgeChartService(
        model: ChartJudgmentModel,
        market: MarketQuery,
        drawings: ChartDrawingQuery,
        listed: ListedStockQuery,
        account: AccountQuery,
        repository: ChartJudgmentRepository,
        clock: Clock,
        thresholds: ThresholdPolicy,
    ) = JudgeChartUseCase(
        model,
        market,
        drawings,
        listed,
        account,
        repository,
        JsonWriter { HttpClients.json.writeValueAsString(it) },
        clock,
        thresholds,
    )
}

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class ChartJudgmentScheduler(
    private val service: JudgeChartUseCase,
) {
    private val log = LoggerFactory.getLogger(ChartJudgmentScheduler::class.java)

    @Scheduled(cron = "0 10 16 * * MON-FRI", zone = "Asia/Seoul")
    fun runKr() = run(Market.KR)

    @Scheduled(cron = "0 30 6 * * TUE-SAT", zone = "Asia/Seoul")
    fun runUs() = run(Market.US)

    fun run(market: Market) {
        if (!service.enabled) return
        try {
            log.info("Chart judgments {}: {}", market, service.judgeWatched(market))
        } catch (e: Exception) {
            log.error("Chart judgment run failed for {}", market, e)
        }
    }
}
