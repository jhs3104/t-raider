package com.traid.support.config

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.time.Clock

@Configuration
@EnableScheduling
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig {
    @Bean
    fun taskScheduler() =
        ThreadPoolTaskScheduler().apply {
            poolSize = 6
            setThreadNamePrefix("traid-sched-")
        }

    @Bean("marketRefreshScheduler")
    fun marketRefreshScheduler() =
        ThreadPoolTaskScheduler().apply {
            poolSize = 1
            setThreadNamePrefix("traid-market-refresh-")
        }
}

@Configuration
class ClockConfig {
    @Bean
    @ConditionalOnMissingBean
    fun clock(): Clock = Clock.systemUTC()
}
