package com.traid.judgment.infra.config

import com.traid.account.query.AccountQuery
import com.traid.account.query.ChartDrawingQuery
import com.traid.common.Market
import com.traid.judgment.command.application.ChartJudgmentModel
import com.traid.judgment.command.application.JsonWriter
import com.traid.judgment.command.application.JudgeChartService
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
    /** OLLAMA_BASE_URL·OLLAMA_MODEL이 비면 꺼진 모델이다. 앱은 그대로 뜬다. */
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
    ) = JudgeChartService(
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

/** 장이 끝난 뒤 관심·보유 종목의 차트를 판정한다. 국내는 평일 16:10, 미국은 06:30(한국 시간, 미국 평일 마감 다음 날 아침). */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class ChartJudgmentScheduler(
    private val service: JudgeChartService,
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
