package com.traid.market.infra.client

import com.traid.common.SessionStatus
import com.traid.market.command.application.GlobalIndicatorProvider
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.news.infra.baseUrl
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.kis.KisRestClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KisUsMarketProvidersTest {
    private lateinit var server: MockWebServer
    private val clock = Clock.fixed(Instant.parse("2026-11-07T12:00:00Z"), ZoneOffset.UTC)
    private val paths = mutableListOf<String>()
    private var failCharts = false
    private var failMinutes = false

    @BeforeEach
    fun up() {
        server =
            MockWebServer().also {
                it.dispatcher =
                    object : Dispatcher() {
                        override fun dispatch(request: RecordedRequest): MockResponse {
                            val code = request.requestUrl?.queryParameter("FID_INPUT_ISCD")
                            paths += request.path!!
                            return when {
                                request.path == "/oauth2/tokenP" ->
                                    json(
                                        """{"access_token":"t","access_token_token_expired":"2026-11-08 12:00:00"}""",
                                    )
                                request.path!!.contains("time-indexchart") ->
                                    if (failMinutes) MockResponse().setResponseCode(500) else json(MINUTES)
                                failCharts -> MockResponse().setResponseCode(500)
                                else -> json(daily(code!!))
                            }
                        }
                    }
                it.start()
            }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun kis(enabled: Boolean = true): KisRestClient {
        val props =
            TraidProperties.Kis(
                if (enabled) "k" else "",
                if (enabled) "s" else "",
                restBaseUrl = server.baseUrl(),
                minRequestInterval = Duration.ZERO,
                rateLimitBackoff = Duration.ZERO,
            )
        return KisRestClient(props, HttpClients.restClient(props.restBaseUrl), clock)
    }

    private val codes = TraidProperties.Codes()

    private fun kisIndex(
        enabled: Boolean = true,
        status: SessionStatus = SessionStatus.CLOSED,
    ) = KisIndexProvider(kis(enabled), codes, { status }, clock)

    private fun kisIndicator(
        enabled: Boolean = true,
        status: SessionStatus = SessionStatus.OPEN,
    ) = KisIndicatorProvider(kis(enabled), codes, { status }, clock)

    private class FakeIndex(
        val behavior: (IndexId) -> IndexQuote,
    ) : IndexQuoteProvider {
        override fun supports(id: IndexId) = true

        override fun quote(id: IndexId) = behavior(id)
    }

    private class FakeIndicator(
        val behavior: (GlobalIndicatorId) -> GlobalIndicatorSnapshot,
    ) : GlobalIndicatorProvider {
        override fun supports(id: GlobalIndicatorId) = true

        override fun snapshot(id: GlobalIndicatorId) = behavior(id)
    }

    private val fredIndex =
        FakeIndex {
            IndexQuote(it, BigDecimal("1"), null, null, null, SessionStatus.CLOSED, "FRED (일별 종가)", true)
        }

    @Test
    fun indexComesFromKis() {
        val q = kisIndex().quote(IndexId.SP500)
        assertEquals(0, BigDecimal("6850.50").compareTo(q.value))
        assertEquals(0, BigDecimal("-12.30").compareTo(q.change))
        assertEquals(0, BigDecimal("-0.0018").compareTo(q.changeRate))
        assertEquals("한국투자증권", q.source)
        assertEquals(SessionStatus.CLOSED, q.status)
        assertEquals(Instant.parse("2026-11-06T21:00:00Z"), q.asOf)
        assertTrue(paths.any { it.contains("FID_INPUT_ISCD=SPX") })
    }

    @Test
    fun indexFallsBackToFredWhenKisDisabledOrFailing() {
        val fallback = FallbackIndexQuoteProvider(kisIndex(enabled = false), listOf(fredIndex))
        assertEquals("FRED (일별 종가)", fallback.quote(IndexId.SP500).source)
        failCharts = true
        val failing = FallbackIndexQuoteProvider(kisIndex(), listOf(fredIndex))
        assertEquals("FRED (일별 종가)", failing.quote(IndexId.SP500).source)
        failCharts = false
        assertEquals("한국투자증권", FallbackIndexQuoteProvider(kisIndex(), listOf(fredIndex)).quote(IndexId.SP500).source)
    }

    @Test
    fun fallbackOnlyCoversWhatKisSupports() {
        val provider = FallbackIndexQuoteProvider(kisIndex(), listOf(fredIndex))
        assertTrue(provider.supports(IndexId.NASDAQ100))
        assertEquals(false, provider.supports(IndexId.KOSPI))
    }

    @Test
    fun indicatorsComeFromKisWithoutNote() {
        val p = kisIndicator()
        val ndx = p.snapshot(GlobalIndicatorId.NASDAQ100)
        assertEquals("한국투자증권", ndx.source)
        assertNull(ndx.displayNote())
        assertEquals(Granularity.INTRADAY, ndx.granularity)
        assertEquals(2, ndx.series.size)
        assertEquals(Instant.parse("2026-11-06T14:30:00Z"), ndx.series.first().time) // 09:30 뉴욕(EST)
        assertEquals(SessionStatus.OPEN, ndx.status)
        assertTrue(paths.any { it.contains("FID_INPUT_ISCD=NDX") })

        val sox = p.snapshot(GlobalIndicatorId.SEMICONDUCTOR)
        assertTrue(paths.any { it.contains("FID_INPUT_ISCD=SOX") })
        assertEquals(Granularity.INTRADAY, sox.granularity)

        val vix = p.snapshot(GlobalIndicatorId.VIX)
        assertEquals(Granularity.DAILY, vix.granularity)
        assertEquals(2, vix.series.size)
        assertTrue(paths.any { it.contains("FID_INPUT_ISCD=VIX") })

        val tenYear = p.snapshot(GlobalIndicatorId.US_10Y)
        assertNull(tenYear.changeRate)
        assertNull(tenYear.status)
        assertTrue(paths.any { it.contains("FID_COND_MRKT_DIV_CODE=I") && it.contains("Y0202") })

        p.snapshot(GlobalIndicatorId.GOLD)
        assertTrue(paths.any { it.contains("FID_COND_MRKT_DIV_CODE=S") && it.contains("NYGOLD") })
        val oil = p.snapshot(GlobalIndicatorId.OIL)
        assertTrue(paths.any { it.contains("WTIF") })
        assertNull(oil.status)
    }

    @Test
    fun minuteFailureFallsBackToDailySeries() {
        failMinutes = true
        val ndx = kisIndicator().snapshot(GlobalIndicatorId.NASDAQ100)
        assertEquals(Granularity.DAILY, ndx.granularity)
        assertEquals(2, ndx.series.size)
        assertEquals("한국투자증권", ndx.source)
    }

    @Test
    fun indicatorFallsBackPerIndicatorWithTheirOwnNote() {
        val etf =
            FakeIndicator {
                GlobalIndicatorSnapshot(it, BigDecimal("1"), null, null, null, Granularity.INTRADAY, emptyList(), "토스증권", true)
            }
        val fredOnly =
            FakeIndicator {
                if (it == GlobalIndicatorId.VIX || it == GlobalIndicatorId.US_10Y) {
                    GlobalIndicatorSnapshot(it, BigDecimal("2"), null, null, null, Granularity.DAILY, emptyList(), "FRED (일별)", true)
                } else {
                    error("FRED가 맡지 않는다")
                }
            }
        val etfFirst =
            object : GlobalIndicatorProvider {
                override fun supports(id: GlobalIndicatorId) = id != GlobalIndicatorId.VIX && id != GlobalIndicatorId.US_10Y

                override fun snapshot(id: GlobalIndicatorId) = etf.snapshot(id)
            }
        failCharts = true
        val p = FallbackIndicatorProvider(kisIndicator(), listOf(etfFirst, fredOnly))
        val sox = p.snapshot(GlobalIndicatorId.SEMICONDUCTOR)
        assertEquals("토스증권", sox.source)
        assertEquals("SOX 지수 대신 SOXX ETF", sox.displayNote())
        assertEquals("FRED (일별)", p.snapshot(GlobalIndicatorId.VIX).source)
        assertEquals("FRED (일별)", p.snapshot(GlobalIndicatorId.US_10Y).source)
        assertEquals("GLD ETF로 대신", p.snapshot(GlobalIndicatorId.GOLD).displayNote())
        assertEquals("USO ETF로 대신", p.snapshot(GlobalIndicatorId.OIL).displayNote())

        val disabled = FallbackIndicatorProvider(kisIndicator(enabled = false), listOf(etfFirst, fredOnly))
        assertEquals("토스증권", disabled.snapshot(GlobalIndicatorId.NASDAQ100).source)
        assertFailsWith<IllegalStateException> {
            FallbackIndicatorProvider(
                kisIndicator(false),
                listOf(fredOnly),
            ).snapshot(GlobalIndicatorId.GOLD)
        }
    }

    @Test
    fun dayMarketCountsAsClosedForRealIndices() {
        assertEquals(SessionStatus.CLOSED, kisIndex(status = SessionStatus.DAY_MARKET).quote(IndexId.NASDAQ100).status)
    }

    private companion object {
        fun daily(code: String) =
            """{"output1":{"ovrs_nmix_prpr":"6850.50","ovrs_nmix_prdy_vrss":"12.30","prdy_vrss_sign":"5","prdy_ctrt":"0.18"},
            "output2":[{"stck_bsop_date":"20261106","ovrs_nmix_prpr":"6850.50"},{"stck_bsop_date":"20261105","ovrs_nmix_prpr":"6862.80"}]}"""

        const val TOKEN = """{"access_token":"t","access_token_token_expired":"2026-11-08 12:00:00"}"""

        const val MINUTES =
            """{"output1":{},"output2":[{"stck_bsop_date":"20261106","stck_cntg_hour":"093100","optn_prpr":"25001.5"},
            {"stck_bsop_date":"20261106","stck_cntg_hour":"093000","optn_prpr":"25000.0"}]}"""
    }
}
