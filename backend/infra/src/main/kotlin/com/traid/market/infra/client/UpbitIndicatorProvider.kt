package com.traid.market.infra.client

import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import com.traid.market.command.domain.vo.SeriesPoint
import com.traid.support.cache.TimedValue
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.http.HttpFailures
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** 비트코인·이더리움 원화 시세(업비트 공개 API, 키 없음). 현재가는 두 마켓을 묶어서 한 번에 받는다. */
@Component
@Profile("!fake")
class UpbitIndicatorProvider(
    private val config: TraidProperties.Upbit,
    clock: Clock,
) : GlobalIndicatorProvider {
    @Autowired
    constructor(props: TraidProperties, clock: Clock) : this(props.upbit, clock)

    private class Ticker(
        val price: BigDecimal,
        val change: BigDecimal,
        val changeRate: BigDecimal,
        val at: Instant,
    )

    private val client = HttpClients.restClient(config.baseUrl)
    private val tickers = TimedValue<Map<String, Ticker>>(clock, TICKER_TTL)

    override fun supports(id: GlobalIndicatorId) = id in MARKETS

    override fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
        if (!config.enabled) return GlobalIndicatorSnapshot.unconfigured(id)
        val market = MARKETS.getValue(id)
        val ticker = tickers.get(::loadTickers)[market] ?: error("$market 현재가 없음")
        return GlobalIndicatorSnapshot(
            id = id,
            value = ticker.price,
            change = ticker.change,
            changeRate = ticker.changeRate,
            asOf = ticker.at,
            granularity = Granularity.INTRADAY,
            series = series(market),
            source = SOURCE,
            configured = true,
        )
    }

    private fun loadTickers(): Map<String, Ticker> {
        val root = get("/v1/ticker?markets={m}", MARKETS.values.joinToString(","))
        return root.associate { n ->
            n.path("market").asString("") to
                Ticker(
                    price = n.number("trade_price"),
                    change = n.number("signed_change_price"),
                    changeRate = n.number("signed_change_rate"),
                    at = Instant.ofEpochMilli(n.path("timestamp").asLong()),
                )
        }
    }

    /** 10분봉 144개(24시간). 응답은 최신 먼저라 뒤집어서 오래된 것부터 돌려준다. 추세선만 실패하면 빈 목록이다. */
    private fun series(market: String): List<SeriesPoint> =
        try {
            get("/v1/candles/minutes/10?market={m}&count={c}", market, SERIES_SIZE)
                .toList()
                .map { n ->
                    SeriesPoint(
                        LocalDateTime.parse(n.path("candle_date_time_utc").asString("")).toInstant(ZoneOffset.UTC),
                        n.number("trade_price"),
                    )
                }.sortedBy { it.time }
        } catch (e: Exception) {
            emptyList()
        }

    private fun get(
        uri: String,
        vararg vars: Any,
    ): JsonNode {
        val body =
            client
                .get()
                .uri(uri, *vars)
                .retrieve()
                .body(String::class.java)
        return HttpFailures.parseJson(body, "업비트 빈 응답")
    }

    /** 업비트는 숫자를 JSON 숫자로 준다. */
    private fun JsonNode.number(name: String): BigDecimal = path(name).decimalValue()

    private companion object {
        const val SOURCE = "업비트"
        const val SERIES_SIZE = 144
        val TICKER_TTL: Duration = Duration.ofSeconds(10)
        val MARKETS = mapOf(GlobalIndicatorId.BITCOIN to "KRW-BTC", GlobalIndicatorId.ETHEREUM to "KRW-ETH")
    }
}
