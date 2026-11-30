package com.traid.market.infra.fake

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.SessionStatus
import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.market.command.domain.vo.SeriesPoint
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import kotlin.math.sin

/** fake 프로필용 글로벌 지표. 시안의 숫자와, 지표마다 다르지만 항상 같은 모양의 추세선을 낸다. */
@Component
@Profile("fake")
class FakeGlobalIndicators(
    private val clock: Clock,
) : GlobalIndicatorProvider {
    private class Sample(
        val value: String,
        val change: String,
        val granularity: Granularity = Granularity.INTRADAY,
        val scale: Int = 2,
    )

    override fun supports(id: GlobalIndicatorId) = true

    override fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
        val s = SAMPLES.getValue(id)
        val value = BigDecimal(s.value)
        val change = BigDecimal(s.change)
        val previous = value - change
        val now = clock.instant()
        val step = if (s.granularity == Granularity.DAILY) Duration.ofDays(1) else Duration.ofMinutes(10)
        val seed = id.ordinal
        val points =
            (POINTS - 1 downTo 0).map { back ->
                val i = POINTS - 1 - back
                // 전일 값에서 시작해 현재 값으로 걸어오는 선에 사인 흔들림을 얹는다. 마지막 점은 현재 값이다.
                val progress = i.toDouble() / (POINTS - 1)
                val wobble = sin((i + seed) / 3.0) * change.abs().toDouble() * 0.6 * (1 - progress)
                val v = previous.toDouble() + change.toDouble() * progress + wobble
                SeriesPoint(now.minus(step.multipliedBy(back.toLong())), BigDecimal(v).setScale(s.scale, RoundingMode.HALF_UP))
            }
        val isRate = id.unit == "%"
        return GlobalIndicatorSnapshot(
            id = id,
            value = value,
            change = change,
            changeRate = if (isRate) null else IndexQuote.rateOf(value, previous),
            asOf = now,
            granularity = s.granularity,
            series = points.dropLast(1) + SeriesPoint(now, value),
            source = "시안 데이터",
            configured = true,
            status = statusOf(id),
        )
    }

    /** 평일만 거래일로 보는 가짜 장 상태. 미국 ETF는 정규장 밖이면 마감이다. */
    private fun statusOf(id: GlobalIndicatorId): SessionStatus? {
        val now = clock.instant()
        val weekday = { d: LocalDate -> d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY }
        return when (id) {
            in KR_IDS -> MarketSessions.status(Market.KR, now, weekday)
            in US_IDS ->
                MarketSessions.status(Market.US, now, weekday).let {
                    if (it == SessionStatus.PRE_OPEN) SessionStatus.CLOSED else it
                }
            else -> null
        }
    }

    private companion object {
        const val POINTS = 48
        val KR_IDS = setOf(GlobalIndicatorId.KOSPI, GlobalIndicatorId.KOSDAQ, GlobalIndicatorId.KR_BOND_3Y, GlobalIndicatorId.KR_BOND_10Y)
        val US_IDS =
            setOf(
                GlobalIndicatorId.NASDAQ100,
                GlobalIndicatorId.SEMICONDUCTOR,
                GlobalIndicatorId.DOLLAR,
                GlobalIndicatorId.GOLD,
                GlobalIndicatorId.OIL,
                GlobalIndicatorId.KOREA_ETF,
            )
        val D = Granularity.DAILY
        val SAMPLES =
            mapOf(
                GlobalIndicatorId.NASDAQ100 to Sample("518.40", "-6.20"),
                GlobalIndicatorId.SEMICONDUCTOR to Sample("254.10", "-4.85"),
                GlobalIndicatorId.VIX to Sample("21.35", "1.42", D),
                GlobalIndicatorId.US_10Y to Sample("4.38", "0.04", D),
                GlobalIndicatorId.US_2Y to Sample("3.91", "0.02", D),
                GlobalIndicatorId.KR_BOND_3Y to Sample("2.84", "-0.01", D),
                GlobalIndicatorId.KR_BOND_10Y to Sample("3.12", "0.02", D),
                GlobalIndicatorId.DOLLAR to Sample("28.62", "0.09"),
                GlobalIndicatorId.USD_KRW to Sample("1384.90", "4.90"),
                GlobalIndicatorId.KOSPI to Sample("3981.60", "33.20"),
                GlobalIndicatorId.KOSDAQ to Sample("902.45", "-3.18"),
                GlobalIndicatorId.KOREA_ETF to Sample("71.30", "0.85"),
                GlobalIndicatorId.GOLD to Sample("312.80", "1.45"),
                GlobalIndicatorId.OIL to Sample("73.15", "-0.62"),
                GlobalIndicatorId.BITCOIN to Sample("133450000", "-1550000", scale = 0),
                GlobalIndicatorId.ETHEREUM to Sample("4850000", "50000", scale = 0),
            )
    }
}
