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
    /**
     * 수집·판정·평가·에이전트가 서로 막지 않도록 작은 풀을 둔다. 에이전트(분위기, 공시 판정·의견)는 로컬 LLM 문에서 오래 기다릴 수 있어서
     * 그 둘이 자리를 잡고 있어도 수집과 판정이 돌게 둘을 더했다(ADR-0021). 그림자 협의(ADR-0022)도 오래 기다릴 수 있어 하나 더 둔다.
     */
    @Bean
    fun taskScheduler() =
        ThreadPoolTaskScheduler().apply {
            poolSize = 6
            setThreadNamePrefix("traid-sched-")
        }

    /** 지표판 1분 갱신 전용 스레드. 읽기가 느려도 위의 작업이 밀리지 않고, 고정 지연이라 겹치지도 않는다. */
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
