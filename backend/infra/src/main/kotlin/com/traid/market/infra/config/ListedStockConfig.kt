package com.traid.market.infra.config

import com.traid.common.Market
import com.traid.market.command.application.ListedStockSource
import com.traid.market.command.application.RefreshListedStocksUseCase
import com.traid.market.command.domain.entity.ListedStock
import com.traid.market.command.domain.repository.ListedStockRepository
import com.traid.market.infra.client.AmexStockMaster
import com.traid.market.infra.client.KosdaqStockMaster
import com.traid.market.infra.client.KospiStockMaster
import com.traid.market.infra.client.NasdaqStockMaster
import com.traid.market.infra.client.NyseStockMaster
import com.traid.market.infra.client.TossStockNameLookup
import com.traid.market.query.StockNameLookup
import com.traid.support.config.TraidProperties
import com.traid.support.kis.KisFuturesMaster
import com.traid.support.toss.TossClient
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

class KisListedStockSource(
    private val props: TraidProperties.Kis,
    private val download: (String) -> ByteArray = KisFuturesMaster::download,
) : ListedStockSource {
    override fun fetch(market: Market): List<ListedStock> =
        when (market) {
            Market.KR ->
                (KospiStockMaster.parse(download(props.kospiMasterUrl)) + KosdaqStockMaster.parse(download(props.kosdaqMasterUrl)))
                    .distinctBy { it.symbol }
            Market.US ->
                (
                    NasdaqStockMaster.parse(download(props.nasdaqMasterUrl)) +
                        NyseStockMaster.parse(download(props.nyseMasterUrl)) +
                        AmexStockMaster.parse(download(props.amexMasterUrl))
                ).distinctBy { it.symbol }
        }
}

@Configuration
class ListedStockConfig {
    @Bean
    @Profile("!fake")
    fun listedStockSource(props: TraidProperties): ListedStockSource = KisListedStockSource(props.kis)

    @Bean
    @Profile("!fake")
    fun stockNameLookup(
        toss: TossClient,
        clock: Clock,
    ): StockNameLookup = TossStockNameLookup(toss, clock)

    @Bean
    @Profile("fake")
    fun fakeStockNameLookup(): StockNameLookup = StockNameLookup.NONE

    @Bean
    fun refreshListedStocksService(
        source: ListedStockSource,
        repository: ListedStockRepository,
        clock: Clock,
    ) = RefreshListedStocksUseCase(source, repository, clock)
}

@Component
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class ListedStockRefreshScheduler(
    private val service: RefreshListedStocksUseCase,
) {
    private val log = LoggerFactory.getLogger(ListedStockRefreshScheduler::class.java)

    @Scheduled(cron = "0 30 7 * * *", zone = "Asia/Seoul")
    fun daily() = run { service.refresh() }

    @EventListener(ApplicationReadyEvent::class)
    fun onStartup() = run { service.refreshEmpty() }

    private fun run(block: () -> Any?) {
        try {
            val report = block()
            if (report != null) log.info("Refreshed listed stocks: {}", report)
        } catch (e: Exception) {
            log.error("Listed stock refresh failed", e)
        }
    }
}
