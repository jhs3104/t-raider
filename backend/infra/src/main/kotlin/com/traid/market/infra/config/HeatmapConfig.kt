package com.traid.market.infra.config

import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.application.IndexConstituentSeed
import com.traid.market.command.application.IndexConstituentSource
import com.traid.market.command.application.RefreshIndexConstituentsUseCase
import com.traid.market.command.domain.repository.IndexConstituentRepository
import com.traid.market.command.domain.vo.HeatmapIndex
import com.traid.market.infra.client.KisOverseasIndexMaster
import com.traid.market.infra.client.Kospi200Master
import com.traid.market.infra.client.SpdrSp500Source
import com.traid.market.infra.client.TossHeatmapQuoteSource
import com.traid.market.infra.file.BundledSeed
import com.traid.market.query.HeatmapQuery
import com.traid.market.query.HeatmapQuoteSource
import com.traid.market.query.HeatmapService
import com.traid.market.query.IndexConstituentQuery
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.kis.KisFuturesMaster
import com.traid.support.toss.TossClient
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.context.event.EventListener
import org.springframework.http.HttpHeaders
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/**
 * 출처(docs/reference/external-apis.md): S&P500은 State Street SPY와 업종 ETF 11개의 공개 xlsx,
 * 코스피200은 한투 kospi_code.mst, 나스닥100은 한투 frgn_code.mst(비중 없음).
 */
class IssuerHoldingsSource(
    private val sp500: () -> ConstituentSnapshot,
    private val kospi200: () -> ConstituentSnapshot,
    private val nasdaq100: () -> ConstituentSnapshot,
) : IndexConstituentSource {
    override fun fetch(index: HeatmapIndex): ConstituentSnapshot? =
        when (index) {
            HeatmapIndex.SP500 -> sp500()
            HeatmapIndex.KOSPI200 -> kospi200()
            HeatmapIndex.NASDAQ100 -> nasdaq100()
        }

    companion object {
        const val USER_AGENT = "t-raider/1.0 (personal use)"

        fun download(url: String): ByteArray =
            try {
                HttpClients
                    .restClient(readTimeout = Duration.ofSeconds(30))
                    .get()
                    .uri(url)
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .retrieve()
                    .body(ByteArray::class.java)
            } catch (e: RuntimeException) {
                throw IllegalStateException("보유 종목 파일 내려받기 실패: ${e.javaClass.simpleName}")
            } ?: throw IllegalStateException("보유 종목 파일 내려받기 실패: 빈 응답")
    }
}

@Configuration
class HeatmapConfig {
    @Bean
    @Profile("!fake")
    fun indexConstituentSource(props: TraidProperties): IndexConstituentSource =
        IssuerHoldingsSource(
            sp500 = { SpdrSp500Source(IssuerHoldingsSource::download).fetch() },
            kospi200 = { Kospi200Master.parse(KisFuturesMaster.download(props.kis.kospiMasterUrl)) },
            nasdaq100 = { KisOverseasIndexMaster.parseNasdaq100(KisFuturesMaster.download(props.kis.overseasIndexMasterUrl)) },
        )

    @Bean
    @Profile("fake")
    fun fakeIndexConstituentSource(): IndexConstituentSource = IndexConstituentSource { null }

    @Bean
    fun indexConstituentSeed(): IndexConstituentSeed = BundledSeed()

    @Bean
    fun refreshIndexConstituentsService(
        source: IndexConstituentSource,
        seed: IndexConstituentSeed,
        repository: IndexConstituentRepository,
        clock: Clock,
    ) = RefreshIndexConstituentsUseCase(source, seed, repository, clock)

    @Bean
    @Profile("!fake")
    fun heatmapQuoteSource(
        toss: TossClient,
        clock: Clock,
    ): HeatmapQuoteSource = TossHeatmapQuoteSource(toss, clock)

    @Bean
    fun heatmapQuery(
        constituents: IndexConstituentQuery,
        quotes: HeatmapQuoteSource,
    ): HeatmapQuery = HeatmapService(constituents, quotes)
}

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class IndexConstituentRefreshScheduler(
    private val service: RefreshIndexConstituentsUseCase,
) {
    private val log = LoggerFactory.getLogger(IndexConstituentRefreshScheduler::class.java)

    @Scheduled(cron = "0 40 7 * * MON", zone = "Asia/Seoul")
    fun weekly() = run { service.seedEmpty() + service.refresh().keys }

    /** 한투 해외 지수 마스터는 매일 05:58 KST 무렵 갱신된다. */
    @Scheduled(cron = "0 30 7 * * *", zone = "Asia/Seoul")
    fun dailyNasdaq100() = run { service.refresh(listOf(HeatmapIndex.NASDAQ100)) }

    @EventListener(ApplicationReadyEvent::class)
    fun onStartup() = run { service.refreshEmpty() }

    private fun run(block: () -> Any?) {
        try {
            block()
        } catch (e: Exception) {
            log.error("Index constituent refresh failed", e)
        }
    }
}
