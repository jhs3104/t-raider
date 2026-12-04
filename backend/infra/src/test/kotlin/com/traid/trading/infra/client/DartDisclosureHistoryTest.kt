package com.traid.trading.infra.client

import com.traid.common.Exchange
import com.traid.common.Symbol
import com.traid.support.config.TraidProperties
import com.traid.support.dart.DartListClient
import com.traid.trading.command.application.DisclosureListing
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DartDisclosureHistoryTest {
    private lateinit var server: MockWebServer
    private val seen = mutableListOf<Triple<String, String, Int>>()

    /** (bgn_de, page_no) → 응답 본문. 없으면 013. */
    private val bodies = HashMap<Pair<String, Int>, String>()

    @BeforeEach
    fun up() {
        server = MockWebServer()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val url = request.requestUrl!!
                    val bgn = url.queryParameter("bgn_de")!!
                    val page = url.queryParameter("page_no")!!.toInt()
                    seen += Triple(bgn, url.queryParameter("end_de")!!, page)
                    val body = bodies[bgn to page] ?: """{"status":"013","message":"조회된 데이타가 없습니다."}"""
                    if (body == "500") return MockResponse().setResponseCode(500)
                    if (body == "EMPTY") return MockResponse().setHeader("Content-Type", "application/json")
                    if (body.startsWith("<")) return MockResponse().setHeader("Content-Type", "text/html").setBody(body)
                    return MockResponse().setHeader("Content-Type", "application/json").setBody(body)
                }
            }
        server.start()
    }

    @AfterEach
    fun down() = server.shutdown()

    private var paced = 0

    private fun history(
        key: String = "dart-key",
        maxPages: Int = DartDisclosureHistory.MAX_PAGES_PER_WINDOW,
        maxCalls: Int = DartDisclosureHistory.DEFAULT_MAX_CALLS,
    ) = DartDisclosureHistory(
        DartListClient(TraidProperties.Dart(key, server.url("/").toString().trimEnd('/'))),
        { paced++ },
        maxCalls = maxCalls,
        maxPagesPerWindow = maxPages,
    )

    private fun page(
        totalPage: Int,
        vararg rows: String,
    ) = """{"status":"000","message":"정상","page_no":1,"page_count":100,"total_count":${rows.size},"total_page":$totalPage,
           "list":[${rows.joinToString(",")}]}"""

    private fun row(
        no: String,
        name: String,
        code: String = "005930",
        cls: String = "Y",
        dt: String = "20250102",
    ) = """{"corp_cls":"$cls","corp_name":"회사$code","corp_code":"00126380","stock_code":"$code","report_nm":"$name",
           "rcept_no":"$no","flr_nm":"x","rcept_dt":"$dt","rm":""}"""

    private fun collect(
        from: LocalDate,
        to: LocalDate,
        h: DartDisclosureHistory = history(),
    ): Pair<List<DisclosureListing>, com.traid.trading.command.application.DisclosureFetchStats> {
        val rows = mutableListOf<DisclosureListing>()
        val stats = h.fetch(from, to) { rows += it }
        return rows to stats
    }

    @Test
    fun theRangeIsSplitIntoWindowsOfAtMostThreeMonthsOldestFirst() {
        assertEquals(
            listOf(
                LocalDate.of(2024, 1, 1) to LocalDate.of(2024, 3, 31),
                LocalDate.of(2024, 4, 1) to LocalDate.of(2024, 6, 30),
                LocalDate.of(2024, 7, 1) to LocalDate.of(2024, 7, 15),
            ),
            DartDisclosureHistory.windows(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 7, 15)),
        )
        assertEquals(
            listOf(LocalDate.of(2024, 11, 30) to LocalDate.of(2025, 2, 27)),
            DartDisclosureHistory.windows(LocalDate.of(2024, 11, 30), LocalDate.of(2025, 2, 27)),
        )
        assertEquals(
            listOf(LocalDate.of(2024, 5, 5) to LocalDate.of(2024, 5, 5)),
            DartDisclosureHistory.windows(LocalDate.of(2024, 5, 5), LocalDate.of(2024, 5, 5)),
        )
        for ((f, t) in DartDisclosureHistory.windows(LocalDate.of(2023, 12, 4), LocalDate.of(2026, 12, 4))) {
            assertFalse(t.isAfter(f.plusMonths(3).minusDays(1)), "$f..$t")
        }
    }

    @Test
    fun pagesEachWindowThroughTotalPageAndAsksForAHundredRows() {
        bodies["20240101" to 1] = page(2, row("20240102000001", "주식소각결정"))
        bodies["20240101" to 2] = page(2, row("20240102000002", "분기보고서", code = "", cls = "E"))
        bodies["20240401" to 1] = page(1, row("20240402000003", "단일판매ㆍ공급계약체결", code = "123456", cls = "K", dt = "20240402"))
        val (rows, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 5, 10))
        assertEquals(
            listOf(Triple("20240101", "20240331", 1), Triple("20240101", "20240331", 2), Triple("20240401", "20240510", 1)),
            seen,
        )
        val first = server.takeRequest().requestUrl!!
        assertEquals("100", first.queryParameter("page_count"))
        assertEquals("dart-key", first.queryParameter("crtfc_key"))
        assertEquals("/api/list.json", first.encodedPath)
        assertEquals(listOf("20240102000001", "20240102000002", "20240402000003"), rows.map { it.rceptNo })
        assertEquals(
            DisclosureListing(
                "20240402000003",
                Exchange.KOSDAQ,
                "회사123456",
                Symbol("123456"),
                "단일판매ㆍ공급계약체결",
                LocalDate.of(2024, 4, 2),
            ),
            rows[2],
        )
        assertNull(rows[1].symbol)
        assertNull(rows[1].exchange)
        assertEquals(Exchange.KOSPI, rows[0].exchange)
        assertEquals(3, stats.calls)
        assertEquals(2, stats.windowsPlanned)
        assertEquals(2, stats.windowsFetched)
        assertTrue(stats.failures.isEmpty())
    }

    @Test
    fun status013IsAnEmptyWindowAndTheNextWindowIsStillFetched() {
        bodies["20240401" to 1] = page(1, row("20240402000003", "주식소각결정"))
        val (rows, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 5, 10))
        assertEquals(1, rows.size)
        assertEquals(2, stats.windowsFetched)
        assertTrue(stats.failures.isEmpty())
    }

    @Test
    fun anErrorStatusStopsAndNamesTheWindowAndPage() {
        bodies["20240101" to 1] = page(2, row("20240102000001", "주식소각결정"))
        bodies["20240101" to 2] = """{"status":"020","message":"요청 제한을 초과하였습니다."}"""
        val (rows, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 9, 10))
        assertEquals(1, rows.size)
        assertEquals(2, stats.calls)
        assertEquals(0, stats.windowsFetched)
        assertEquals(3, stats.windowsPlanned)
        val failure = stats.failures.single()
        assertEquals(LocalDate.of(2024, 1, 1), failure.windowFrom)
        assertEquals(LocalDate.of(2024, 3, 31), failure.windowTo)
        assertEquals(2, failure.page)
        assertTrue(failure.reason.startsWith("status=020 요청 제한"), failure.reason)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun anHttpErrorStopsWithoutTheKeyInTheReason() {
        bodies["20240101" to 1] = "500"
        val (_, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1))
        val failure = stats.failures.single()
        assertEquals(1, failure.page)
        assertTrue(failure.reason.contains("500"), failure.reason)
        assertFalse(failure.reason.contains("dart-key"))
    }

    @Test
    fun anUnreachableServerStopsWithoutTheKeyInTheReason() {
        server.shutdown()
        val (_, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1))
        assertFalse(
            stats.failures
                .single()
                .reason
                .contains("dart-key"),
        )
    }

    @Test
    fun aWindowWithMorePagesThanTheCapStopsInsteadOfTruncating() {
        bodies["20240101" to 1] = page(3, row("20240102000001", "주식소각결정"))
        bodies["20240101" to 2] = page(3, row("20240102000002", "주식소각결정"))
        val (rows, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1), history(maxPages = 2))
        assertEquals(2, rows.size)
        assertEquals(3, stats.failures.single().page)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun everyCallWaitsForThePacerFirst() {
        bodies["20240101" to 1] = page(2, row("20240102000001", "주식소각결정"))
        bodies["20240101" to 2] = page(2, row("20240102000002", "주식소각결정"))
        collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 9, 10))
        assertEquals(4, server.requestCount)
        assertEquals(server.requestCount, paced)
    }

    @Test
    fun withoutAKeyItIsDisabled() {
        assertFalse(history(key = "").enabled)
        assertTrue(history().enabled)
    }

    @Test
    fun aPaceOutsideZeroToFiveIsClampedInsteadOfFailing() {
        assertEquals(5.0, DartDisclosureHistory.clampPerSecond(5.5))
        assertEquals(DartDisclosureHistory.DEFAULT_PER_SECOND, DartDisclosureHistory.clampPerSecond(0.0))
        assertEquals(DartDisclosureHistory.DEFAULT_PER_SECOND, DartDisclosureHistory.clampPerSecond(-1.0))
        assertEquals(DartDisclosureHistory.DEFAULT_PER_SECOND, DartDisclosureHistory.clampPerSecond(Double.NaN))
        assertEquals(5.0, DartDisclosureHistory.clampPerSecond(Double.POSITIVE_INFINITY))
        assertEquals(2.5, DartDisclosureHistory.clampPerSecond(2.5))
        DartDisclosureHistory.pacer(50.0)
    }

    @Test
    fun anEmptyBodyStopsWithItsPage() {
        bodies["20240101" to 1] = page(2, row("20240102000001", "주식소각결정"))
        bodies["20240101" to 2] = "EMPTY"
        val (rows, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1))
        assertEquals(1, rows.size)
        val failure = stats.failures.single()
        assertEquals("empty body", failure.reason)
        assertEquals(2, failure.page)
    }

    @Test
    fun anUnreadableReceiptDateStopsBeforeThePageIsHandedOn() {
        bodies["20240101" to 1] = page(1, row("20240102000001", "주식소각결정"), row("20240102000002", "주식소각결정", dt = "2024-01-02"))
        var handed = 0
        val stats = history().fetch(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1)) { handed++ }
        assertEquals(0, handed)
        assertEquals("unreadable rcept_dt", stats.failures.single().reason)
        assertEquals(1, stats.failures.single().page)
    }

    @Test
    fun anHtmlPageInsteadOfJsonStopsWithOnlyTheExceptionClassName() {
        bodies["20240101" to 1] = "<html><body>점검 중 dart-key</body></html>"
        val (_, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 2, 1))
        val reason = stats.failures.single().reason
        assertTrue(Regex("^[A-Za-z]+$").matches(reason), reason)
        assertFalse(reason.contains("html"))
    }

    @Test
    fun theRunStopsAtTheCallCap() {
        bodies["20240101" to 1] = page(3, row("20240102000001", "주식소각결정"))
        bodies["20240101" to 2] = page(3, row("20240102000002", "주식소각결정"))
        bodies["20240101" to 3] = page(3, row("20240102000003", "주식소각결정"))
        val (rows, stats) = collect(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 9, 10), history(maxCalls = 2))
        assertEquals(2, rows.size)
        assertEquals(2, stats.calls)
        assertEquals(2, server.requestCount)
        val failure = stats.failures.single()
        assertEquals(3, failure.page)
        assertTrue(failure.reason.contains("call cap"), failure.reason)
    }
}
