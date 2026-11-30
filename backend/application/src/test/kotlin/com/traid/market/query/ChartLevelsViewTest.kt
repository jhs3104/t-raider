package com.traid.market.query

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

/**
 * 계산 코드를 `com.traid.common`으로 옮긴 뒤에도 시장 컨텍스트의 차트 API 출력이 같다는 것을 못 박는다.
 * 기대값은 옮기기 전 코드(`com.traid.market.command.domain.ChartLevels`)가 같은 입력에 낸 값이다.
 */
class ChartLevelsViewTest {
    private val t0 = Instant.parse("2026-01-01T00:00:00Z")

    private fun candles(): List<CandleView> =
        (0 until 60).map { i ->
            val wave = kotlin.math.round(10 * kotlin.math.sin(i / 4.0) * 100) / 100.0
            val close = 100 + wave + i * 0.2
            CandleView(
                t0.plusSeconds(i * 86_400L),
                BigDecimal.valueOf(close - 0.3),
                BigDecimal.valueOf(close + 1.5),
                BigDecimal.valueOf(close - 1.5),
                BigDecimal.valueOf(close),
                BigDecimal.valueOf(1000.0 + (i % 7) * 100),
            )
        }

    @Test
    fun `daily chart levels keep their values`() {
        val v = chartLevelsOf(candles(), "1d")
        assertEquals(
            "ChartLevelsView(levels=[PriceLevelView(kind=SUPPORT, price=97.3, touches=1, firstTouch=2026-02-14T00:00:00Z, lastTouch=2026-02-14T00:00:00Z), PriceLevelView(kind=SUPPORT, price=117.79, touches=1, firstTouch=2026-02-02T00:00:00Z, lastTouch=2026-02-02T00:00:00Z), PriceLevelView(kind=SUPPORT, price=92.31, touches=1, firstTouch=2026-01-20T00:00:00Z, lastTouch=2026-01-20T00:00:00Z)], trendLines=[TrendLineView(direction=RISING, from=ChartPointView(time=2026-01-20T00:00:00Z, price=92.31), to=ChartPointView(time=2026-02-14T00:00:00Z, price=97.3), last=ChartPointView(time=2026-03-01T00:00:00Z, price=100.294), slope=0.1995999999999998, broken=false)], summary=LevelSummaryView(lastClose=119.98, supportDistancePct=1.8253042173695597, resistanceDistancePct=null, atr=3.4564285714285705, volumeRatio=1.0038610038610039))",
            v.toString(),
        )
    }
}
