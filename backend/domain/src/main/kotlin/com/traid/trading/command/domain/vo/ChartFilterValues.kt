package com.traid.trading.command.domain.vo

import com.traid.trading.command.domain.service.Rejection
import java.math.BigDecimal

/** 차트 거름망이 본 값. 통과한 진입 주문의 입력 스냅샷에 남긴다. 선과 ATR은 코드가 일봉에서 계산한 사실이고 AI 판단이 아니다. */
data class ChartFilterReading(
    val price: BigDecimal,
    val atr: Double,
    /** 지금 가격 위 가장 가까운 저항선. 없으면 null. */
    val resistance: Double?,
    /** (저항선 - 가격) / ATR. 저항선이 없으면 null. */
    val roomAtr: Double?,
    /** 깨지지 않은 내려오는 추세선의 마지막 봉 자리 가격. 그런 선이 없으면 null. */
    val fallingTrendline: Double?,
) {
    val belowFallingTrendline: Boolean get() = fallingTrendline != null && price.toDouble() < fallingTrendline
}

sealed interface ChartFilterResult {
    data class Passed(
        val reading: ChartFilterReading,
    ) : ChartFilterResult

    /** [reading]은 일봉이 없거나 모자라면([Rejection.CHART_UNAVAILABLE]) null이다. */
    data class Rejected(
        val reason: String,
        val reading: ChartFilterReading?,
    ) : ChartFilterResult
}
