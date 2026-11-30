package com.traid.common

enum class Exchange(
    val market: Market,
    val label: String,
) {
    KOSPI(Market.KR, "코스피"),
    KOSDAQ(Market.KR, "코스닥"),
    NASDAQ(Market.US, "나스닥"),
    NYSE(Market.US, "NYSE"),
    AMEX(Market.US, "AMEX"),
}
