package com.traid.support.toss

import com.traid.common.Symbol
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpFailures
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * 토스증권 읽기 전용 클라이언트. GET과 토큰 발급만 한다. 모든 요청은 TossOrderPathGuard를 먼저 통과한다.
 * 키가 비어 있으면(enabled=false) 호출은 요청을 보내지 않고 IllegalStateException을 던진다.
 * 예외 메시지에는 경로와 상태 코드만 담고 토큰·비밀값·원본 예외는 담지 않는다.
 * 토큰은 저장소(DB)를 통해 다른 프로세스와 공유한다(TossTokenCache). 401을 받으면 캐시한 토큰을 버리고 저장소의 더 새 토큰이나 새로 발급한 토큰으로 딱 한 번 다시 보낸다. 또 401이면 그대로 실패한다.
 */
class TossClient(
    private val props: TraidProperties.Toss,
    private val http: RestClient,
    clock: Clock = Clock.systemUTC(),
    private val limits: TossRateLimits = TossRateLimits(),
    tokenStore: TossTokenStore = InMemoryTossTokenStore(),
    private val credentials: TossCredentialProvider =
        TossCredentialProvider(
            props,
            null,
            TossCredentialCipher(
                java.nio.file.Path
                    .of("unused"),
            ),
            clock,
        ),
) {
    private val tokens = TossTokenCache(credentials, http, clock, tokenStore)

    /** 키가 있는가(DB 또는 환경변수). 없으면 어떤 요청도 보내지 않는다. */
    val enabled: Boolean get() = credentials.enabled

    fun prices(symbols: List<Symbol>): List<TossPrice> =
        if (symbols.isEmpty()) {
            emptyList()
        } else {
            get("/api/v1/prices", listOf("symbols" to symbols.joinToString(",") { it.value }), gate = limits.quotes)
                .path("result")
                .items()
                .map { it.toPrice() }
        }

    fun candles(
        symbol: Symbol,
        interval: String,
        count: Int,
        before: OffsetDateTime? = null,
    ): TossCandlePage =
        get(
            "/api/v1/candles",
            listOf("symbol" to symbol.value, "interval" to interval, "count" to count, "before" to before?.format(ISO)),
            gate = limits.candles,
        ).path("result").toCandlePage()

    /** 종목 기본 정보(이름). 읽기 전용 GET이다. */
    fun stocks(symbols: List<Symbol>): List<TossStock> =
        if (symbols.isEmpty()) {
            emptyList()
        } else {
            get("/api/v1/stocks", listOf("symbols" to symbols.joinToString(",") { it.value }))
                .path("result")
                .items()
                .map { it.toStock() }
        }

    fun indicatorPrices(symbols: List<String>): List<TossPrice> =
        get("/api/v1/market-indicators/prices", listOf("symbols" to symbols.joinToString(",")), gate = limits.quotes)
            .path("result")
            .items()
            .map { it.toPrice() }

    fun indicatorCandles(
        symbol: String,
        interval: String,
        count: Int,
        before: OffsetDateTime? = null,
    ): TossCandlePage {
        require(INDICATOR.matches(symbol)) { "지원하지 않는 지표 심볼" }
        return get(
            "/api/v1/market-indicators/$symbol/candles",
            listOf("interval" to interval, "count" to count, "before" to before?.format(ISO)),
            gate = limits.candles,
        ).path("result").toCandlePage()
    }

    fun accounts(): List<TossAccount> = get("/api/v1/accounts").path("result").items().map { it.toAccount() }

    fun holdings(accountSeq: Long): List<TossHolding> =
        get("/api/v1/holdings", accountSeq = accountSeq)
            .path("result")
            .path("items")
            .items()
            .map { it.toHolding() }

    /** dateTime을 주면 그 시각의 환율이다. */
    fun exchangeRate(dateTime: OffsetDateTime? = null): TossExchangeRate =
        get(
            "/api/v1/exchange-rate",
            listOf("baseCurrency" to "USD", "quoteCurrency" to "KRW", "dateTime" to dateTime?.format(ISO)),
        ).path("result").toExchangeRate()

    fun usCalendar(date: LocalDate? = null): TossCalendar =
        get("/api/v1/market-calendar/US", listOf("date" to date?.toString())).path("result").toCalendar(us = true)

    fun krCalendar(date: LocalDate? = null): TossCalendar =
        get("/api/v1/market-calendar/KR", listOf("date" to date?.toString())).path("result").toCalendar(us = false)

    internal fun get(
        path: String,
        params: List<Pair<String, Any?>> = emptyList(),
        accountSeq: Long? = null,
        gate: TossRateGate? = null,
    ): JsonNode {
        TossOrderPathGuard.check(path)
        check(credentials.enabled) { "토스 키가 설정되지 않았다" }
        val query = params.filter { it.second != null }
        val token = tokens.token()
        val body =
            HttpFailures.redacted("토스 요청 실패: $path") {
                try {
                    gate?.acquire()
                    send(path, query, accountSeq, token)
                } catch (e: RestClientResponseException) {
                    if (e.statusCode.value() == TOO_MANY_REQUESTS) gate?.rateLimited()
                    if (e.statusCode.value() != UNAUTHORIZED) throw e
                    val replacement = tokens.replace(token)
                    gate?.acquire()
                    send(path, query, accountSeq, replacement)
                }
            }
        gate?.succeeded()
        return HttpFailures.parseJson(body, "토스 요청 실패: $path 빈 응답")
    }

    private fun send(
        path: String,
        query: List<Pair<String, Any?>>,
        accountSeq: Long?,
        token: String,
    ): String? =
        http
            .get()
            .uri { b ->
                b.path(path)
                query.forEachIndexed { i, (k, _) -> b.queryParam(k, "{p$i}") }
                b.build(query.indices.associate { "p$it" to query[it].second.toString() })
            }.headers { h ->
                h.setBearerAuth(token)
                accountSeq?.let { h.set(ACCOUNT_HEADER, it.toString()) }
            }.retrieve()
            .body(String::class.java)

    private companion object {
        const val ACCOUNT_HEADER = "X-Tossinvest-Account"
        const val UNAUTHORIZED = 401
        const val TOO_MANY_REQUESTS = 429
        val ISO: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        val INDICATOR = Regex("^[A-Z0-9_]{1,20}$")
    }
}
