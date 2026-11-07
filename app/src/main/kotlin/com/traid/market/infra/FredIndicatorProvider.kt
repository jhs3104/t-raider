package com.traid.market.infra

import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.domain.GlobalIndicatorId
import com.traid.market.command.domain.GlobalIndicatorSnapshot
import com.traid.market.command.domain.Granularity
import com.traid.market.command.domain.IndexQuote
import com.traid.market.command.domain.SeriesPoint
import com.traid.support.config.TraidProperties
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Clock

/** VIX와 미국 국채 금리의 일별 값(FRED). 장중 값이 아니라 전 거래일 종가라 카드에 "일별"로 적는다. */
@Component
@Profile("!fake")
class FredIndicatorProvider(
    private val config: TraidProperties.Fred,
    private val clock: Clock,
) : GlobalIndicatorProvider {
    @Autowired
    constructor(props: TraidProperties, clock: Clock) : this(props.fred, clock)

    private val observations = FredObservations(config)

    override fun supports(id: GlobalIndicatorId) = id in SERIES

    override fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
        if (!config.enabled) return GlobalIndicatorSnapshot.unconfigured(id)
        val recent = observations.fetch(SERIES.getValue(id), REQUEST_LIMIT).take(SERIES_SIZE)
        val last = recent.firstOrNull() ?: error("FRED 관측값 없음")
        val previous = recent.getOrNull(1)
        val isRate = id.unit == "%"
        return GlobalIndicatorSnapshot(
            id = id,
            value = last.second,
            change = previous?.let { last.second - it.second },
            // 금리는 %p 차이만 보인다.
            changeRate = if (isRate) null else previous?.let { IndexQuote.rateOf(last.second, it.second) },
            asOf = FredObservations.usClose(last.first),
            granularity = Granularity.DAILY,
            series = recent.reversed().map { (date, v) -> SeriesPoint(FredObservations.usClose(date), v) },
            source = SOURCE,
            configured = true,
        )
    }

    private companion object {
        const val SOURCE = "FRED (일별)"
        const val REQUEST_LIMIT = 40
        const val SERIES_SIZE = 30
        val SERIES =
            mapOf(
                GlobalIndicatorId.VIX to "VIXCLS",
                GlobalIndicatorId.US_10Y to "DGS10",
                GlobalIndicatorId.US_2Y to "DGS2",
            )
    }
}
