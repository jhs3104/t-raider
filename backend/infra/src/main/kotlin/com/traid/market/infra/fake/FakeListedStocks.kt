package com.traid.market.infra.fake

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.market.command.application.ListedStockSource
import com.traid.market.command.domain.entity.ListedStock
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

/** fake 프로필용 상장 종목. 마스터 파일을 내려받지 않는다. 갱신 최소 크기를 넘기려고 같은 몇 종목을 번호 붙여 늘린다. */
@Component
@Profile("fake")
class FakeListedStocks : ListedStockSource {
    override fun fetch(market: Market): List<ListedStock> {
        val base =
            when (market) {
                Market.KR ->
                    listOf("005930" to "삼성전자", "005935" to "삼성전자우", "000660" to "SK하이닉스", "373220" to "LG에너지솔루션", "035420" to "NAVER")
                Market.US -> listOf("NVDA" to "엔비디아", "AAPL" to "애플", "TSLA" to "테슬라", "MSFT" to "마이크로소프트", "AMZN" to "아마존닷컴")
            }
        val filler = (1..FILLER).map { i -> (if (market == Market.KR) "9%05d".format(i) else "ZZ%03d".format(i)) to "샘플종목$i" }
        return (base + filler).map { (code, name) ->
            ListedStock(
                Symbol(code),
                name,
                market,
                if (market ==
                    Market.KR
                ) {
                    Exchange.KOSPI
                } else {
                    Exchange.NASDAQ
                },
            )
        }
    }

    private companion object {
        const val FILLER = 100
    }
}
