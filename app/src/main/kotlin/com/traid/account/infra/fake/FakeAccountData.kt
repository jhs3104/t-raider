package com.traid.account.infra.fake

import com.traid.account.command.application.HoldingsSource
import com.traid.account.command.application.WatchlistService
import com.traid.account.query.HoldingView
import com.traid.common.Market
import com.traid.common.Symbol
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.math.BigDecimal

/** fake 프로필용 고정 보유 종목. */
@Component
@Profile("fake")
class FakeHoldingsSource : HoldingsSource {
    override val enabled = true

    override fun holdings() =
        listOf(
            HoldingView(
                Symbol("005930"),
                Market.KR,
                "삼성전자",
                BigDecimal("10"),
                BigDecimal("68000"),
                BigDecimal("71200"),
                BigDecimal("0.047059"),
            ),
            HoldingView(
                Symbol("NVDA"),
                Market.US,
                "NVIDIA",
                BigDecimal("5"),
                BigDecimal("120.50"),
                BigDecimal("131.20"),
                BigDecimal("0.088797"),
            ),
        )
}

/** fake 프로필 기동 때 관심 종목 몇 개를 넣는다. add가 멱등이라 다시 돌려도 안전하다. */
@Component
@Profile("fake")
class FakeWatchlistSeed(
    private val watchlist: WatchlistService,
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        watchlist.add(Symbol("TSLA"), Market.US, "테슬라")
        watchlist.add(Symbol("000660"), Market.KR, "SK하이닉스")
    }
}
