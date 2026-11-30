package com.traid.market.command.domain.vo

import com.traid.common.Market

/** 선언 순서가 화면 순서다: 미국 → 야간선물 → 코스피. */
enum class IndexId(
    val label: String,
    val market: Market,
) {
    NASDAQ_COMPOSITE("나스닥", Market.US),
    SP500("S&P500", Market.US),
    NASDAQ100("나스닥100", Market.US),
    KOSPI200_NIGHT_FUTURES("코스피200 야간선물", Market.KR),
    KOSPI("코스피", Market.KR),
}
