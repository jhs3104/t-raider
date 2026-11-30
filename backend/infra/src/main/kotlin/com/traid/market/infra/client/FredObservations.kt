package com.traid.market.infra.client

import com.traid.common.Market
import com.traid.common.zone
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.http.HttpFailures
import com.traid.support.http.trimmedText
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

internal class FredObservations(
    private val config: TraidProperties.Fred,
) {
    private val client = HttpClients.restClient(config.baseUrl)

    fun fetch(
        seriesId: String,
        limit: Int,
    ): List<Pair<LocalDate, BigDecimal>> {
        val body =
            // api_key가 URL에 들어가므로 URL이 담긴 원본 예외를 달지 않는다.
            HttpFailures.redacted("FRED request failed:") {
                client
                    .get()
                    .uri(
                        "/fred/series/observations?series_id={s}&api_key={k}&file_type=json&sort_order=desc&limit={l}",
                        seriesId,
                        config.apiKey,
                        limit,
                    ).retrieve()
                    .body(String::class.java)
            }
        val root = HttpFailures.parseJson(body, "FRED empty response")
        return root
            .path("observations")
            .mapNotNull { o ->
                val value = o.trimmedText("value")
                if (value.isEmpty() || value == ".") {
                    null
                } else {
                    LocalDate.parse(o.path("date").asString("")) to BigDecimal(value)
                }
            }
    }

    companion object {
        fun usClose(date: LocalDate): Instant = ZonedDateTime.of(date, LocalTime.of(16, 0), Market.US.zone()).toInstant()
    }
}
