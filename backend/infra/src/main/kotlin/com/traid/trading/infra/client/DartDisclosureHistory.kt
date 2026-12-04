package com.traid.trading.infra.client

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.dart.DartListClient
import com.traid.support.dart.DartListPage
import com.traid.trading.command.application.DisclosureFetchFailure
import com.traid.trading.command.application.DisclosureFetchStats
import com.traid.trading.command.application.DisclosureHistorySource
import com.traid.trading.command.application.DisclosureListing
import com.traid.trading.infra.adapter.RequestPacer
import java.time.Duration
import java.time.LocalDate

/**
 * 시장 전체 과거 공시를 DART `list.json`으로 받는다(ADR-0034 1단계). 회사 코드 없이 부르므로 한 번에 3개월 안쪽 기간만 묻는다.
 * DART는 호출 속도 한도를 문서에 두지 않아서 [pace]로 스스로 늦춘다. `020`(요청 제한)의 기준은 "일반적으로 20,000건 이상"이고
 * 하루 단위·키 단위인지 문서에 없다. 뉴스 수집이 같은 키를 쓰므로 한 실행의 호출 수를 [maxCalls]로 묶는다.
 * `013`(조회된 데이터 없음)은 빈 기간이고, 그 밖의 상태나 HTTP 실패는 거기서 멈추고 기간과 쪽을 남긴다.
 */
class DartDisclosureHistory(
    private val client: DartListClient,
    private val pace: () -> Unit,
    private val maxCalls: Int = DEFAULT_MAX_CALLS,
    private val maxPagesPerWindow: Int = MAX_PAGES_PER_WINDOW,
) : DisclosureHistorySource {
    override val enabled: Boolean get() = client.enabled

    override fun fetch(
        from: LocalDate,
        to: LocalDate,
        onPage: (List<DisclosureListing>) -> Unit,
    ): DisclosureFetchStats {
        val windows = windows(from, to)
        var calls = 0
        var fetched = 0

        fun stop(
            start: LocalDate,
            end: LocalDate,
            page: Int,
            reason: String,
        ) = DisclosureFetchStats(calls, windows.size, fetched, listOf(DisclosureFetchFailure(start, end, page, reason)))

        for ((start, end) in windows) {
            var page = 1
            var totalPages = 1
            while (page <= totalPages) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("disclosure fetch cancelled")
                if (page > maxPagesPerWindow) return stop(start, end, page, "more than $maxPagesPerWindow pages (total_page=$totalPages)")
                if (calls >= maxCalls) return stop(start, end, page, "call cap reached: $maxCalls calls in this run")
                pace()
                calls++
                val result =
                    try {
                        client.page(start, end, page)
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: Exception) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException("disclosure fetch cancelled")
                        // HttpFailures가 만든 메시지에는 키가 없다. 그 밖의 예외는 본문이 섞일 수 있어 종류만 남긴다.
                        return stop(start, end, page, if (e is IllegalStateException) e.message.orEmpty() else e.javaClass.simpleName)
                    } ?: return stop(start, end, page, "empty body")
                when (result.status) {
                    "000" -> Unit
                    "013" -> break
                    "020" -> return stop(start, end, page, "status=020 요청 제한 message=${result.message.take(MAX_MESSAGE)}")
                    else -> return stop(start, end, page, "status=${result.status} message=${result.message.take(MAX_MESSAGE)}")
                }
                val rows = listings(result) ?: return stop(start, end, page, "unreadable rcept_dt")
                totalPages = result.totalPage
                onPage(rows)
                page++
            }
            fetched++
        }
        return DisclosureFetchStats(calls, windows.size, fetched, emptyList())
    }

    private fun listings(page: DartListPage): List<DisclosureListing>? =
        page.rows.map { row ->
            val on = runCatching { LocalDate.parse(row.rceptDt, DartListClient.DATE) }.getOrNull() ?: return null
            DisclosureListing(
                row.rceptNo,
                exchangeOf(row.corpCls),
                row.corpName,
                Symbol.normalize(Market.KR, row.stockCode),
                row.reportName,
                on,
            )
        }

    companion object {
        /** 시장 전체 3개월이 이만큼(50만 건)을 넘지 않을 것으로 본다(추정, 확인하지 않았다). 넘으면 잘라 내지 않고 실패로 남긴다. */
        const val MAX_PAGES_PER_WINDOW = 5_000

        /** 3년 추정치(7,500~22,500번)의 가운데쯤. DART 요청 제한 안내의 "20,000건"보다 낮게 두어 뉴스 수집 몫을 남긴다. */
        const val DEFAULT_MAX_CALLS = 15_000

        /** 문서에 속도 한도가 없어 보수적으로 잡은 상한. */
        const val MAX_PER_SECOND = 5.0

        const val DEFAULT_PER_SECOND = 4.0

        private const val MAX_MESSAGE = 100

        private val log = org.slf4j.LoggerFactory.getLogger(DartDisclosureHistory::class.java)

        /** DART `corp_cls`: Y 유가증권(코스피), K 코스닥. 그 밖(N 코넥스, E 기타)은 거래소 없음으로 본다. */
        fun exchangeOf(corpCls: String): Exchange? =
            when (corpCls) {
                "Y" -> Exchange.KOSPI
                "K" -> Exchange.KOSDAQ
                else -> null
            }

        /** 각 기간은 시작일부터 3개월에서 하루를 뺀 날까지다(양 끝 포함). 오래된 기간부터다. */
        fun windows(
            from: LocalDate,
            to: LocalDate,
        ): List<Pair<LocalDate, LocalDate>> =
            generateSequence(from) { it.plusMonths(3) }
                .takeWhile { !it.isAfter(to) }
                .map { start -> start to minOf(start.plusMonths(3).minusDays(1), to) }
                .toList()

        /** 설정이 범위 밖이면 앱을 멈추지 않고 경고를 남기고 (0, 5] 안으로 옮긴다. 0 이하나 NaN은 기본값으로 쓴다. */
        fun clampPerSecond(perSecond: Double): Double {
            val clamped =
                when {
                    perSecond.isNaN() || perSecond <= 0 -> DEFAULT_PER_SECOND
                    perSecond > MAX_PER_SECOND -> MAX_PER_SECOND
                    else -> perSecond
                }
            if (clamped != perSecond) {
                log.warn("traid.backtest.dart-requests-per-second={} is outside (0, {}]; using {}", perSecond, MAX_PER_SECOND, clamped)
            }
            return clamped
        }

        fun pacer(perSecond: Double): () -> Unit {
            val pacer = RequestPacer(Duration.ofNanos((1_000_000_000L / clampPerSecond(perSecond)).toLong()))
            return pacer::acquire
        }
    }
}
