package com.traid.account.infra.config

import com.traid.account.command.application.ChartDrawingUseCase
import com.traid.account.command.application.WatchlistUseCase
import com.traid.account.command.domain.repository.ChartDrawingRepository
import com.traid.account.command.domain.repository.WatchlistRepository
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class AccountConfig {
    @Bean
    fun watchlistService(
        repository: WatchlistRepository,
        clock: Clock,
    ) = WatchlistUseCase(repository, clock)

    @Bean
    fun chartDrawingService(
        repository: ChartDrawingRepository,
        clock: Clock,
    ) = ChartDrawingUseCase(repository, clock)
}
