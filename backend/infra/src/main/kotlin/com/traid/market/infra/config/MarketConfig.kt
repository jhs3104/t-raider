package com.traid.market.infra.config

import com.traid.market.command.application.GlobalIndicatorBoardService
import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.application.IndexBoardService
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.application.IndicatorObservationRecorder
import com.traid.market.command.application.ThrottledIndicatorRecorder
import com.traid.market.command.domain.repository.IndicatorObservationRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class MarketConfig {
    @Bean
    fun indicatorObservationRecorder(repository: IndicatorObservationRepository): IndicatorObservationRecorder =
        ThrottledIndicatorRecorder(repository)

    @Bean
    fun indexBoardService(
        providers: List<IndexQuoteProvider>,
        clock: Clock,
        recorder: IndicatorObservationRecorder,
    ) = IndexBoardService(providers, clock, recorder)

    @Bean
    fun globalIndicatorBoardService(
        providers: List<GlobalIndicatorProvider>,
        clock: Clock,
        recorder: IndicatorObservationRecorder,
    ) = GlobalIndicatorBoardService(providers, clock, recorder = recorder)
}
