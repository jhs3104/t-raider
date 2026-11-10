package com.traid.common

/**
 * 종목이 상장된 거래소. 시장(Market)은 거래 시간·통화 같은 논리에, 거래소는 표시와 벤치마크 선택에 쓴다.
 * 여러 영역(시세, 평가, 화면)이 같이 쓰는 값이라 공유 커널에 둔다.
 */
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
