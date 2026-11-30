package com.traid.account.infra.config

import com.traid.account.command.application.ChartDrawingService
import com.traid.account.command.application.WatchlistService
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
    ) = WatchlistService(repository, clock)

    @Bean
    fun chartDrawingService(
        repository: ChartDrawingRepository,
        clock: Clock,
    ) = ChartDrawingService(repository, clock)
}
