package com.traid.account.infra

import com.traid.account.command.application.ChartDrawingService
import com.traid.account.command.application.WatchlistService
import com.traid.account.command.domain.ChartDrawingRepository
import com.traid.account.command.domain.WatchlistRepository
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
