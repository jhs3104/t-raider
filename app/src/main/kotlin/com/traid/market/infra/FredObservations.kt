package com.traid.market.infra

import com.traid.common.Market
import com.traid.common.zone
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

/** FRED 시계열 관측값 읽기. 지수 어댑터와 글로벌 지표 어댑터가 함께 쓴다. */
internal class FredObservations(
    private val config: TraidProperties.Fred,
) {
    private val client = HttpClients.restClient(config.baseUrl)

    /** 최신 순, "." 값은 제외. */
    fun fetch(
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

    companion object {
        /** 관측일의 미국 장 마감 시각(16:00 뉴욕). */
        fun usClose(date: LocalDate): Instant = ZonedDateTime.of(date, LocalTime.of(16, 0), Market.US.zone()).toInstant()
    }
}
