package com.traid.market.infra.config

import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.infra.client.FallbackIndexQuoteProvider
import com.traid.market.infra.client.FallbackIndicatorProvider
import com.traid.market.infra.client.FredIndexProvider
import com.traid.market.infra.client.FredIndicatorProvider
import com.traid.market.infra.client.KisIndexProvider
import com.traid.market.infra.client.KisIndicatorProvider
import com.traid.market.infra.client.TossIndicatorProvider
import com.traid.market.infra.client.TossSessionStatus
import com.traid.support.config.TraidProperties
import com.traid.support.kis.KisRestClient
import com.traid.support.toss.TossClient
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import java.time.Clock

/**
 * 미국 지수·원자재·금리는 한투를 먼저 쓰고, 꺼져 있거나 실패하면 기존 출처(FRED·토스 ETF)로 내려간다.
 * 보드는 목록에서 맡을 수 있는 첫 출처를 고르므로 가장 앞에 오도록 순서를 준다.
 */
@Configuration
@Profile("!fake")
class KisMarketConfig {
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun kisFirstIndexProvider(
        props: TraidProperties,
        kis: KisRestClient,
        toss: TossClient,
        fred: FredIndexProvider,
        clock: Clock,
    ): IndexQuoteProvider =
        FallbackIndexQuoteProvider(
            KisIndexProvider(kis, props.kis.codes, TossSessionStatus(toss, clock)::us, clock),
            listOf(fred),
        )

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun kisFirstIndicatorProvider(
        props: TraidProperties,
        kis: KisRestClient,
        toss: TossClient,
        tossIndicators: TossIndicatorProvider,
        fred: FredIndicatorProvider,
        clock: Clock,
    ): GlobalIndicatorProvider =
        FallbackIndicatorProvider(
            KisIndicatorProvider(kis, props.kis.codes, TossSessionStatus(toss, clock)::us, clock),
            listOf(tossIndicators, fred),
        )
}
