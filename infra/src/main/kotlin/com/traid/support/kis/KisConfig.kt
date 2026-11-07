package com.traid.support.kis

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.ApplicationListener
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import java.time.Clock

@Configuration
@Profile("!fake")
class KisConfig {
    @Bean
    fun kisApprovalClient(props: TraidProperties) = KisApprovalClient(props.kis, HttpClients.restClient(props.kis.restBaseUrl))

    @Bean
    fun kisRestClient(
        props: TraidProperties,
        clock: Clock,
    ) = KisRestClient(props.kis, HttpClients.restClient(props.kis.restBaseUrl), clock)

    @Bean
    fun kisFuturesCodeResolver(props: TraidProperties) = KisFuturesCodeResolver(props.kis)
}

/** 스케줄링이 꺼져 있으면(테스트) 스트림 빈이 없다. 키가 없어도 시작하지 않는다. */
@Configuration
@Profile("!fake")
@ConditionalOnProperty("traid.scheduling.enabled", havingValue = "true", matchIfMissing = true)
class KisStreamConfig {
    @Bean(destroyMethod = "stop")
    fun kisNightFuturesStream(
        props: TraidProperties,
        approval: KisApprovalClient,
        codes: KisFuturesCodeResolver,
        sink: NightFuturesTickSink,
        clock: Clock,
    ) = KisNightFuturesStream(props.kis, approval, codes, sink, clock)

    @Bean
    fun kisNightFuturesStarter(
        props: TraidProperties,
        stream: KisNightFuturesStream,
    ) = ApplicationListener<ApplicationReadyEvent> { if (props.kis.enabled) stream.start() }
}
