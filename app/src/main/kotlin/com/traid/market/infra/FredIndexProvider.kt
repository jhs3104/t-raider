package com.traid.market.infra

import com.traid.common.Market
import com.traid.common.SessionStatus
import com.traid.common.zone
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.DailyBar
import com.traid.market.command.domain.IndexId
import com.traid.market.command.domain.IndexQuote
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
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

    private val client = HttpClients.restClient(config.baseUrl)

    override fun supports(id: IndexId) = id in SERIES

    override fun quote(id: IndexId): IndexQuote {
        if (!config.enabled) return IndexQuote.unconfigured(id, "FRED 키 미설정")
        val latest = observations(SERIES.getValue(id), 10).take(2)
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
        return observations("NASDAQCOM", limit.toInt())
            .filter { it.first in from..to }
            .sortedBy { it.first }
            .map { (date, v) -> DailyBar(date, v, v, v, v, BigDecimal.ZERO) }
    }

    /** 최신 순, "." 값은 제외. */
    private fun observations(
        seriesId: String,
        limit: Int,
    ): List<Pair<LocalDate, BigDecimal>> {
        val body =
            try {
                client
                    .get()
                    .uri(
                        "/fred/series/observations?series_id={s}&api_key={k}&file_type=json&sort_order=desc&limit={l}",
                        seriesId,
                        config.apiKey,
                        limit,
                    ).retrieve()
                    .body(String::class.java)
            } catch (e: RestClientException) {
                // api_key가 URL에 들어가므로 URL이 담긴 원본 예외를 달지 않는다.
                val status = (e as? RestClientResponseException)?.statusCode?.value()
                throw IllegalStateException("FRED request failed: ${e.javaClass.simpleName}" + (status?.let { " status=$it" } ?: ""))
            }
        val root = body?.let { HttpClients.json.readTree(it) } ?: throw IllegalStateException("FRED empty response")
        return root
            .path("observations")
            .mapNotNull { o ->
                val value = o.path("value").asString("").trim()
                if (value.isEmpty() || value == ".") {
                    null
                } else {
                    LocalDate.parse(o.path("date").asString("")) to BigDecimal(value)
                }
            }
    }

    private fun usClose(date: LocalDate): Instant = ZonedDateTime.of(date, LocalTime.of(16, 0), Market.US.zone()).toInstant()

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
