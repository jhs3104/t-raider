package com.traid.common

import java.time.ZoneId

enum class Market {
    KR,
    US,
    ;

    companion object {
        private val KR_SYMBOL = Regex("^(?=.*[0-9])[A-Za-z0-9]{6}$")

        /** 종목 코드 모양으로 시장을 짐작한다: 숫자가 섞인 영숫자 6자리면 국내, 아니면 미국. */
        fun inferFrom(symbol: String): Market = if (KR_SYMBOL.matches(symbol.trim())) KR else US
    }
}

fun Market.zone(): ZoneId =
    when (this) {
        Market.KR -> ZoneId.of("Asia/Seoul")
        Market.US -> ZoneId.of("America/New_York")
    }

fun Market.currency(): Currency =
    when (this) {
        Market.KR -> Currency.KRW
        Market.US -> Currency.USD
    }
