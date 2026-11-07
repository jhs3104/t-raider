package com.traid.market.infra

import com.traid.common.SessionStatus
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.DailyBar
import com.traid.market.command.domain.IndexId
import com.traid.market.command.domain.IndexQuote
import com.traid.support.config.TraidProperties
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 미국 지수의 일별 종가(FRED). 장중 값이 아니라 "어젯밤 미국장 마감" 용도다. */
@Component
@Profile("!fake")
class FredIndexProvider(
    private val config: TraidProperties.Fred,
    private val clock: Clock,
) : IndexQuoteProvider {
    @Autowired
    constructor(props: TraidProperties, clock: Clock) : this(props.fred, clock)

    private val fred = FredObservations(config)

    override fun supports(id: IndexId) = id in SERIES

    override fun quote(id: IndexId): IndexQuote {
        if (!config.enabled) return IndexQuote.unconfigured(id, "FRED 키 미설정")
        val latest = fred.fetch(SERIES.getValue(id), 10).take(2)
        val last = latest.firstOrNull() ?: return IndexQuote.failed(id, SOURCE)
        val previous = latest.getOrNull(1)
        return IndexQuote(
            id = id,
            value = last.second,
            change = previous?.let { last.second - it.second },
            changeRate = previous?.let { IndexQuote.rateOf(last.second, it.second) },
            asOf = usClose(last.first),
            status = SessionStatus.CLOSED,
            source = SOURCE,
            configured = true,
        )
    }

    /** 나스닥 종합 일별 종가를 from..to로 잘라 시가=고가=저가=종가, 거래량 0인 일봉으로 돌려준다. 오래된 날짜부터. */
    fun benchmarkBars(
        from: LocalDate,
        to: LocalDate,
    ): List<DailyBar> {
        if (!config.enabled) return emptyList()
        val limit = (ChronoUnit.DAYS.between(from, LocalDate.now(clock)) + 10).coerceIn(10, MAX_LIMIT)
        return fred
            .fetch("NASDAQCOM", limit.toInt())
            .filter { it.first in from..to }
            .sortedBy { it.first }
            .map { (date, v) -> DailyBar(date, v, v, v, v, BigDecimal.ZERO) }
    }

    private fun usClose(date: LocalDate): Instant = FredObservations.usClose(date)

    private companion object {
        const val SOURCE = "FRED (일별 종가)"
        const val MAX_LIMIT = 100000L
        val SERIES =
            mapOf(
                IndexId.NASDAQ_COMPOSITE to "NASDAQCOM",
                IndexId.SP500 to "SP500",
                IndexId.NASDAQ100 to "NASDAQ100",
            )
    }
}
