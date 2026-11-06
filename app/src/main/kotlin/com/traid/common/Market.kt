package com.traid.common

import java.time.ZoneId

enum class Market { KR, US }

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
