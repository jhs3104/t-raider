package com.traid.market.infra

import com.traid.market.command.application.GlobalIndicatorBoardService
import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.application.IndexBoardService
import com.traid.market.command.application.IndexQuoteProvider
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class MarketConfig {
    @Bean
    fun indexBoardService(
        providers: List<IndexQuoteProvider>,
        clock: Clock,
    ) = IndexBoardService(providers, clock)

    @Bean
    fun globalIndicatorBoardService(
        providers: List<GlobalIndicatorProvider>,
        clock: Clock,
    ) = GlobalIndicatorBoardService(providers, clock)
}
