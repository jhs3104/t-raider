package com.traid.market.infra.heatmap

import com.traid.market.command.application.ConstituentSnapshot
import com.traid.market.command.application.IndexConstituentSeed
import com.traid.market.command.application.IndexConstituentSource
import com.traid.market.command.application.RefreshIndexConstituentsService
import com.traid.market.command.domain.HeatmapIndex
import com.traid.market.command.domain.IndexConstituentRepository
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
 * 나스닥100은 확인된 출처가 없어 다루지 않는다.
 */
class IssuerHoldingsSource(
    private val sp500: () -> ConstituentSnapshot,
    private val kospi200: () -> ConstituentSnapshot,
) : IndexConstituentSource {
    override fun fetch(index: HeatmapIndex): ConstituentSnapshot? =
        when (index) {
            HeatmapIndex.SP500 -> sp500()
            HeatmapIndex.KOSPI200 -> kospi200()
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

/** 매주 월요일 07:40 KST에 갱신한다. 앱이 뜰 때 비어 있는 지수는 시드로 채우고 바로 내려받아 본다. */
@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class IndexConstituentRefreshScheduler(
    private val service: RefreshIndexConstituentsService,
) {
    private val log = LoggerFactory.getLogger(IndexConstituentRefreshScheduler::class.java)

    @Scheduled(cron = "0 40 7 * * MON", zone = "Asia/Seoul")
    fun weekly() = run { service.seedEmpty() + service.refresh().keys }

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
