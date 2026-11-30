package com.traid.market.infra.config

import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.application.IndexConstituentSeed
import com.traid.market.command.application.IndexConstituentSource
import com.traid.market.command.application.RefreshIndexConstituentsService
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
 * 자동으로 받는 출처 (2026-11-10 확인, docs/reference/external-apis.md):
 * - S&P500: State Street SPY와 업종 ETF 11개의 공개 xlsx.
 * - 코스피200: 한투 종목 마스터(kospi_code.mst)의 코스피200 편입 표시와 시가총액.
 * - 나스닥100: 한투 해외 지수 구성 마스터(frgn_code.mst)의 나스닥100 편입 표시(2026-11-23 확인). 비중은 없다.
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

    /** fake 프로필은 외부에서 받지 않고 번들 시드만 쓴다. */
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
    ) = RefreshIndexConstituentsService(source, seed, repository, clock)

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

/** 매주 월요일 07:40 KST에 갱신하고(나스닥100은 매일 07:30 KST 따로),  앱이 뜰 때 비어 있는 지수는 시드로 채우고 바로 내려받아 본다. */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class IndexConstituentRefreshScheduler(
    private val service: RefreshIndexConstituentsService,
) {
    private val log = LoggerFactory.getLogger(IndexConstituentRefreshScheduler::class.java)

    @Scheduled(cron = "0 40 7 * * MON", zone = "Asia/Seoul")
    fun weekly() = run { service.seedEmpty() + service.refresh().keys }

    /** 한투 해외 지수 마스터는 매일(05:58 KST 무렵) 갱신된다. 나스닥100만 받아 본다. 실패하면 마지막 정상 데이터를 둔다. */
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
