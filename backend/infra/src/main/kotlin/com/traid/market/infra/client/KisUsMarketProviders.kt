package com.traid.market.infra.client

import com.traid.common.SessionStatus
import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.market.command.domain.vo.SeriesPoint
import com.traid.support.config.TraidProperties
import com.traid.support.kis.KisDailyChart
import com.traid.support.kis.KisRestClient
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

private const val KIS_SOURCE = "한국투자증권"
private const val LOOKBACK_DAYS = 60L
private const val DAILY_SERIES_SIZE = 30
private const val MINUTE_SERIES_SIZE = 120
private val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
private val log = LoggerFactory.getLogger("com.traid.market.infra.client.KisUsMarketProviders")

/** 첫째 출처 실패를 남긴다. 한투 예외 메시지에는 경로, 상태 코드, 한투 오류 코드(msg_cd)와 정리한 msg1만 있고 키·토큰은 없다. */
private fun logFallback(
    id: String,
    e: Throwable,
) = log.warn("first source failed id={} cause={}: {}", id, e.javaClass.simpleName, e.message)

/** 지수 자체는 데이마켓(주간거래)이 없으므로 그 구간은 마감으로 본다. */
private fun indexStatus(status: () -> SessionStatus): SessionStatus =
    status().let { if (it == SessionStatus.DAY_MARKET) SessionStatus.CLOSED else it }

private fun KisRestClient.recentDaily(
    item: TraidProperties.KisItem,
    clock: Clock,
): KisDailyChart {
    val today = clock.instant().atZone(NEW_YORK).toLocalDate()
    return dailyChart(item.marketDiv, item.code, today.minusDays(LOOKBACK_DAYS), today)
}

/** 한투 REST로 받는 미국 지수 3개(나스닥 종합, S&P500, 나스닥100). 꺼져 있으면 unconfigured를 돌려줘 대체 출처가 맡는다. */
class KisIndexProvider(
    private val kis: KisRestClient,
    private val codes: TraidProperties.Codes,
    private val usStatus: () -> SessionStatus,
    private val clock: Clock,
) : IndexQuoteProvider {
    private val items =
        mapOf(IndexId.NASDAQ_COMPOSITE to codes.nasdaq, IndexId.SP500 to codes.sp500, IndexId.NASDAQ100 to codes.nasdaq100)

    override fun supports(id: IndexId) = id in items

    override fun quote(id: IndexId): IndexQuote {
        if (!kis.enabled) return IndexQuote.unconfigured(id, "한투 키 미설정")
        val chart = kis.recentDaily(items.getValue(id), clock)
        val status = indexStatus(usStatus)
        val latest = chart.rows.lastOrNull()
        return IndexQuote(
            id = id,
            value = chart.head.price,
            change = chart.head.change,
            changeRate = chart.head.changeRate,
            asOf = asOf(status, latest?.date),
            status = status,
            source = KIS_SOURCE,
            configured = true,
        )
    }

    private fun asOf(
        status: SessionStatus,
        lastDate: LocalDate?,
    ): Instant = if (status == SessionStatus.OPEN || lastDate == null) clock.instant() else FredObservations.usClose(lastDate)
}

/** 한투 REST로 받는 글로벌 지표: 나스닥100·SOX·VIX·미 10년물·금·WTI. */
class KisIndicatorProvider(
    private val kis: KisRestClient,
    private val codes: TraidProperties.Codes,
    private val usStatus: () -> SessionStatus,
    private val clock: Clock,
) : GlobalIndicatorProvider {
    private val items =
        mapOf(
            GlobalIndicatorId.NASDAQ100 to codes.nasdaq100,
            GlobalIndicatorId.SEMICONDUCTOR to codes.sox,
            GlobalIndicatorId.VIX to codes.vix,
            GlobalIndicatorId.US_10Y to codes.us10y,
            GlobalIndicatorId.GOLD to codes.gold,
            GlobalIndicatorId.OIL to codes.wti,
        )

    override fun supports(id: GlobalIndicatorId) = id in items

    override fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
        if (!kis.enabled) return GlobalIndicatorSnapshot.unconfigured(id)
        val item = items.getValue(id)
        val chart = kis.recentDaily(item, clock)
        val status = if (id in INDEX_IDS) indexStatus(usStatus) else null
        val minutes = if (id in INTRADAY_IDS) minuteSeries(item.code) else emptyList()
        val intraday = minutes.isNotEmpty()
        val series =
            if (intraday) {
                minutes
            } else {
                chart.rows.takeLast(DAILY_SERIES_SIZE).map { SeriesPoint(FredObservations.usClose(it.date), it.close) }
            }
        return GlobalIndicatorSnapshot(
            id = id,
            value = chart.head.price,
            change = chart.head.change,
            // 금리는 %p 차이만 보인다.
            changeRate = if (id.unit == "%") null else chart.head.changeRate,
            asOf = if (status == SessionStatus.OPEN || series.isEmpty()) clock.instant() else series.last().time,
            granularity = if (intraday) Granularity.INTRADAY else Granularity.DAILY,
            series = series,
            source = KIS_SOURCE,
            configured = true,
            status = status,
            note = null,
        )
    }

    /** 분봉을 못 받으면 빈 목록이고, 호출한 쪽이 일별 값으로 대신한다. */
    private fun minuteSeries(code: String): List<SeriesPoint> =
        try {
            kis
                .indexMinuteChart(code)
                .takeLast(MINUTE_SERIES_SIZE)
                .map { SeriesPoint(ZonedDateTime.of(it.date, it.time, NEW_YORK).toInstant(), it.price) }
        } catch (e: Exception) {
            emptyList()
        }

    private companion object {
        val INTRADAY_IDS = setOf(GlobalIndicatorId.NASDAQ100, GlobalIndicatorId.SEMICONDUCTOR)
        val INDEX_IDS = setOf(GlobalIndicatorId.NASDAQ100, GlobalIndicatorId.SEMICONDUCTOR, GlobalIndicatorId.VIX)
    }
}

/**
 * 첫째 출처로 받고, 꺼져 있거나(unconfigured) 값이 없거나 예외가 나면 대체 출처 중 맡을 수 있는 첫 번째로 받는다.
 * 지수·지표 id를 따로 다루지 않는다.
 */
class FallbackIndexQuoteProvider(
    private val primary: IndexQuoteProvider,
    private val fallbacks: List<IndexQuoteProvider>,
) : IndexQuoteProvider {
    override fun supports(id: IndexId) = primary.supports(id)

    override fun quote(id: IndexId): IndexQuote {
        val first = runCatching { primary.quote(id) }.onFailure { logFallback(id.name, it) }.getOrNull()
        if (first != null && first.configured && first.value != null) return first
        val fallback = fallbacks.firstOrNull { it.supports(id) } ?: error("대체 출처 없음: $id")
        return fallback.quote(id)
    }
}

class FallbackIndicatorProvider(
    private val primary: GlobalIndicatorProvider,
    private val fallbacks: List<GlobalIndicatorProvider>,
) : GlobalIndicatorProvider {
    override fun supports(id: GlobalIndicatorId) = primary.supports(id)

    override fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
        val first = runCatching { primary.snapshot(id) }.onFailure { logFallback(id.name, it) }.getOrNull()
        if (first != null && first.configured && first.value != null) return first
        val fallback = fallbacks.firstOrNull { it.supports(id) } ?: error("대체 출처 없음: $id")
        return fallback.snapshot(id)
    }
}
