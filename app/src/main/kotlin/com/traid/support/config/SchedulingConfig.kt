package com.traid.support.config

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.time.Clock

/** traid.scheduling.enabled=false이면 스케줄러가 꺼진다. 테스트는 이 값을 끈다. */
@Configuration
@EnableScheduling
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfig {
    /** 수집·판정·평가가 한 스레드를 나눠 쓰며 서로 막지 않도록 작은 풀을 둔다. */
    @Bean
    fun taskScheduler() =
        ThreadPoolTaskScheduler().apply {
            poolSize = 3
            setThreadNamePrefix("traid-sched-")
        }
}

@Configuration
class ClockConfig {
    @Bean
    @ConditionalOnMissingBean
    fun clock(): Clock = Clock.systemUTC()
}
