package com.traid.support.toss

import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

/** 토스 응답 모델. 숫자는 전부 문자열(decimal)로 오므로 BigDecimal로 읽는다. 모르는 필드는 무시한다. */
data class TossPrice(
    val symbol: String,
    val timestamp: OffsetDateTime?,
    val lastPrice: BigDecimal,
    val currency: String?,
)

data class TossCandle(
    val timestamp: OffsetDateTime,
    val open: BigDecimal,
    val high: BigDecimal,
    val low: BigDecimal,
    val close: BigDecimal,
    val volume: BigDecimal,
    val currency: String?,
)

/** candles는 최신 봉부터. nextBefore가 null이면 더 이전 봉이 없다. */
data class TossCandlePage(
    val candles: List<TossCandle>,
    val nextBefore: OffsetDateTime?,
)

data class TossAccount(
    val accountNo: String,
    val accountSeq: Long,
    val accountType: String,
)

data class TossHolding(
    val symbol: String,
    val name: String,
    val marketCountry: String?,
    val currency: String?,
    val quantity: BigDecimal,
    val lastPrice: BigDecimal?,
    val averagePurchasePrice: BigDecimal?,
)

data class TossHoldings(
    val items: List<TossHolding>,
)

data class TossExchangeRate(
    val rate: BigDecimal,
    val midRate: BigDecimal?,
    val validFrom: OffsetDateTime?,
    val validUntil: OffsetDateTime?,
)

/** tradingDay: KR은 integrated 세션이 있을 때, US는 어느 세션이든 하나라도 있을 때 true. 휴장이면 false. */
data class TossCalendarDay(
    val date: LocalDate,
    val tradingDay: Boolean,
    /** 미국 데이마켓(주간거래) 시작·종료. 응답에 없거나 읽지 못하면 null. */
    val dayMarket: Pair<Instant, Instant>? = null,
)

data class TossCalendar(
    val today: TossCalendarDay,
    val previousBusinessDay: TossCalendarDay,
    val nextBusinessDay: TossCalendarDay,
)

internal fun JsonNode.items(): List<JsonNode> = buildList { for (n in this@items) add(n) }

internal fun JsonNode.text(name: String): String? =
    path(name)
        .takeIf {
            !it.isNull && !it.isMissingNode
        }?.asString()
        ?.takeIf { it.isNotBlank() }

internal fun JsonNode.decimal(name: String): BigDecimal? = text(name)?.let { BigDecimal(it) }

internal fun JsonNode.time(name: String): OffsetDateTime? = text(name)?.let { OffsetDateTime.parse(it) }

internal fun JsonNode.requireDecimal(name: String): BigDecimal = decimal(name) ?: error("토스 응답에 $name 이(가) 없다")

internal fun JsonNode.toPrice() = TossPrice(text("symbol") ?: "", time("timestamp"), requireDecimal("lastPrice"), text("currency"))

internal fun JsonNode.toCandle() =
    TossCandle(
        timestamp = time("timestamp") ?: error("토스 응답에 timestamp 가 없다"),
        open = requireDecimal("openPrice"),
        high = requireDecimal("highPrice"),
        low = requireDecimal("lowPrice"),
        close = requireDecimal("closePrice"),
        volume = decimal("volume") ?: BigDecimal.ZERO,
        currency = text("currency"),
    )

internal fun JsonNode.toCandlePage() = TossCandlePage(path("candles").items().map { it.toCandle() }, time("nextBefore"))

internal fun JsonNode.toAccount() =
    TossAccount(
        accountNo = text("accountNo") ?: "",
        accountSeq = path("accountSeq").asLong(),
        accountType = text("accountType") ?: "",
    )

internal fun JsonNode.toHolding() =
    TossHolding(
        symbol = text("symbol") ?: "",
        name = text("name") ?: "",
        marketCountry = text("marketCountry"),
        currency = text("currency"),
        quantity = decimal("quantity") ?: BigDecimal.ZERO,
        lastPrice = decimal("lastPrice"),
        averagePurchasePrice = decimal("averagePurchasePrice"),
    )

internal fun JsonNode.toExchangeRate() = TossExchangeRate(requireDecimal("rate"), decimal("midRate"), time("validFrom"), time("validUntil"))

private val US_SESSIONS = listOf("dayMarket", "preMarket", "regularMarket", "afterMarket")

private fun JsonNode.present(name: String): Boolean = !path(name).isNull && !path(name).isMissingNode

internal fun JsonNode.toCalendarDay(sessionNames: List<String>?): TossCalendarDay {
    val date = LocalDate.parse(text("date") ?: error("토스 응답에 date 가 없다"))
    val trading = if (sessionNames == null) present("integrated") else sessionNames.any(::present)
    val dayMarket = if (sessionNames == null) null else dayMarketWindow()
    return TossCalendarDay(date, trading, dayMarket)
}

/** dayMarket{startTime, endTime}. 모양이 다르면 null이라 정규장 규칙만 쓴다. */
private fun JsonNode.dayMarketWindow(): Pair<Instant, Instant>? =
    try {
        val node = path("dayMarket")
        val start = node.time("startTime")?.toInstant()
        val end = node.time("endTime")?.toInstant()
        if (start != null && end != null) start to end else null
    } catch (e: Exception) {
        null
    }

internal fun JsonNode.toCalendar(us: Boolean): TossCalendar {
    val names = if (us) US_SESSIONS else null
    return TossCalendar(
        path("today").toCalendarDay(names),
        path("previousBusinessDay").toCalendarDay(names),
        path("nextBusinessDay").toCalendarDay(names),
    )
}
