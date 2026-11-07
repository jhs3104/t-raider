package com.traid.support.toss

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import java.time.Clock

@Configuration
@Profile("!fake")
class TossConfig {
    @Bean
    fun tossClient(
        props: TraidProperties,
        clock: Clock,
    ) = TossClient(props.toss, HttpClients.restClient(props.toss.baseUrl), clock)
}
