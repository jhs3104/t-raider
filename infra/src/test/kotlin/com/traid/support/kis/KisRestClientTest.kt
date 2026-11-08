package com.traid.support.kis

import com.traid.news.infra.baseUrl
import com.traid.news.infra.jsonResponse
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.testsupport.MutableClock
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KisRestClientTest {
    private lateinit var server: MockWebServer
    private val clock = MutableClock(Instant.parse("2026-11-09T00:00:00Z"))

    @BeforeEach
    fun up() {
        server = MockWebServer().also { it.start() }
    }

    @AfterEach
    fun down() = server.shutdown()

    private fun client(key: String = "my-app-key"): KisRestClient {
        val props =
            TraidProperties.Kis(
                key,
                if (key.isEmpty()) "" else "my-app-secret",
                restBaseUrl = server.baseUrl(),
                minRequestInterval = Duration.ZERO,
                rateLimitBackoff = Duration.ZERO,
            )
        return KisRestClient(props, HttpClients.restClient(props.restBaseUrl), clock)
    }

    // 2026-11-09 09:00 KST = 00:00Z 이므로 만료는 하루 뒤 같은 시각.
    private fun token(value: String = "tok-1") =
        jsonResponse("""{"access_token":"$value","access_token_token_expired":"2026-11-10 09:00:00","expires_in":86400}""")

    private fun daily() = jsonResponse(DAILY)

    private fun fetch(c: KisRestClient) = c.dailyChart("N", "SPX", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 6))

    @Test
    fun tokenIsIssuedOnceAndReused() {
        server.enqueue(token())
        server.enqueue(daily())
        server.enqueue(daily())
        val c = client()
        fetch(c)
        fetch(c)
        val issue = server.takeRequest()
        assertEquals("POST", issue.method)
        assertEquals("/oauth2/tokenP", issue.path)
        val body = HttpClients.json.readTree(issue.body.readUtf8())
        assertEquals("client_credentials", body.path("grant_type").asString())
        assertEquals("my-app-key", body.path("appkey").asString())
        assertEquals("my-app-secret", body.path("appsecret").asString())
        val first = server.takeRequest()
        assertEquals("Bearer tok-1", first.getHeader("authorization"))
        assertEquals("FHKST03030100", first.getHeader("tr_id"))
        assertEquals("my-app-key", first.getHeader("appkey"))
        assertEquals("P", first.getHeader("custtype"))
        assertEquals("Bearer tok-1", server.takeRequest().getHeader("authorization"))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun tokenIsRefreshedTenMinutesBeforeExpiry() {
        server.enqueue(token("tok-1"))
        server.enqueue(daily())
        server.enqueue(token("tok-2"))
        server.enqueue(daily())
        val c = client()
        fetch(c)
        clock.now = Instant.parse("2026-11-09T23:51:00Z") // 만료 9분 전
        fetch(c)
        server.takeRequest()
        server.takeRequest()
        server.takeRequest()
        assertEquals("Bearer tok-2", server.takeRequest().getHeader("authorization"))
    }

    @Test
    fun neverIssuesTwiceWithinAMinute() {
        server.enqueue(MockResponse().setResponseCode(500))
        val c = client()
        assertFailsWith<IllegalStateException> { fetch(c) }
        clock.now = clock.now.plusSeconds(30)
        val e = assertFailsWith<IllegalStateException> { fetch(c) }
        assertTrue(e.message!!.contains("1분"))
        assertEquals(1, server.requestCount)
        clock.now = clock.now.plusSeconds(31)
        server.enqueue(token())
        server.enqueue(daily())
        fetch(c)
        assertEquals(3, server.requestCount)
    }

    @Test
    fun rateLimitIsRetriedOnce() {
        server.enqueue(token())
        server.enqueue(rateLimited())
        server.enqueue(daily())
        val chart = fetch(client())
        assertEquals(0, BigDecimal("6850.50").compareTo(chart.head.price))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun errorCarriesKisCodeAndMessageOnly() {
        server.enqueue(token())
        server.enqueue(
            MockResponse()
                .setResponseCode(500)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"rt_cd":"1","msg_cd":"EGW00105","msg1":"유효하지 않은 my-app-secret\n가짜 로그 줄",
                    "appkey":"my-app-key","token":"tok-1"}""",
                ),
        )
        val e = assertFailsWith<IllegalStateException> { fetch(client()) }
        val message = e.message!!
        assertTrue(message.contains("msg_cd=EGW00105"))
        assertFalse(message.contains("my-app-key"))
        assertFalse(message.contains("my-app-secret"))
        assertFalse(message.contains("tok-1"))
        assertFalse(message.contains("\n"))
    }

    @Test
    fun zeroPriceIsTreatedAsNoValue() {
        server.enqueue(token())
        server.enqueue(jsonResponse("""{"rt_cd":"0","output1":{"ovrs_nmix_prpr":"0.00"},"output2":[]}"""))
        assertFailsWith<IllegalStateException> { fetch(client()) }
    }

    private fun rateLimited() =
        MockResponse()
            .setResponseCode(500)
            .setHeader("Content-Type", "application/json")
            .setBody("""{"rt_cd":"1","msg_cd":"EGW00201","msg1":"초당 거래건수를 초과하였습니다."}""")

    @Test
    fun unauthorizedDropsTokenAndRetriesOnce() {
        server.enqueue(token("tok-1"))
        server.enqueue(daily())
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(token("tok-2"))
        server.enqueue(daily())
        val c = client()
        fetch(c)
        clock.now = clock.now.plusSeconds(120)
        val chart = fetch(c)
        assertEquals(0, BigDecimal("6850.50").compareTo(chart.head.price))
        repeat(2) { server.takeRequest() }
        server.takeRequest() // 401
        assertEquals("/oauth2/tokenP", server.takeRequest().path)
        assertEquals("Bearer tok-2", server.takeRequest().getHeader("authorization"))
    }

    @Test
    fun secondUnauthorizedFailsWithoutLooping() {
        server.enqueue(token("tok-1"))
        server.enqueue(MockResponse().setResponseCode(401))
        val e = assertFailsWith<IllegalStateException> { fetch(client()) }
        // 재발급은 1분 제한에 걸리므로 두 번째 호출은 일어나지 않는다.
        assertEquals(2, server.requestCount)
        assertFalse(e.message!!.contains("tok-1"))
    }

    @Test
    fun errorsContainNoSecrets() {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"echo":"my-app-key my-app-secret tok-1"}"""))
        val e = assertFailsWith<IllegalStateException> { fetch(client()) }
        listOf("my-app-key", "my-app-secret", "tok-1").forEach { assertFalse(e.message!!.contains(it)) }
        assertEquals(null, e.cause)
        clock.now = clock.now.plusSeconds(61)
        server.enqueue(token("tok-1"))
        server.enqueue(MockResponse().setResponseCode(500).setBody("my-app-key tok-1"))
        val e2 = assertFailsWith<IllegalStateException> { fetch(client()) }
        listOf("my-app-key", "my-app-secret", "tok-1").forEach { assertFalse(e2.message!!.contains(it)) }
        assertTrue(e2.message!!.contains("500"))
    }

    @Test
    fun parsesDailyChartSignAndPercent() {
        server.enqueue(token())
        server.enqueue(daily())
        val chart = fetch(client())
        server.takeRequest()
        val url = server.takeRequest().requestUrl!!
        assertEquals("/uapi/overseas-price/v1/quotations/inquire-daily-chartprice", url.encodedPath)
        assertEquals("N", url.queryParameter("FID_COND_MRKT_DIV_CODE"))
        assertEquals("SPX", url.queryParameter("FID_INPUT_ISCD"))
        assertEquals("20261001", url.queryParameter("FID_INPUT_DATE_1"))
        assertEquals("20261106", url.queryParameter("FID_INPUT_DATE_2"))
        assertEquals("D", url.queryParameter("FID_PERIOD_DIV_CODE"))
        assertEquals(0, BigDecimal("6850.50").compareTo(chart.head.price))
        assertEquals(0, BigDecimal("-12.30").compareTo(chart.head.change))
        assertEquals(0, BigDecimal("-0.0018").compareTo(chart.head.changeRate)) // -0.18%
        // 오래된 날짜부터 정렬된다.
        assertEquals(listOf(LocalDate.of(2026, 11, 5), LocalDate.of(2026, 11, 6)), chart.rows.map { it.date })
        assertEquals(0, BigDecimal("6862.80").compareTo(chart.rows.first().close))
    }

    @Test
    fun risingSignKeepsPositive() {
        server.enqueue(token())
        server.enqueue(jsonResponse(DAILY.replace("\"prdy_vrss_sign\":\"5\"", "\"prdy_vrss_sign\":\"2\"")))
        val chart = fetch(client())
        assertEquals(0, BigDecimal("12.30").compareTo(chart.head.change))
        assertEquals(0, BigDecimal("0.0018").compareTo(chart.head.changeRate))
    }

    @Test
    fun parsesMinuteChart() {
        server.enqueue(token())
        server.enqueue(
            jsonResponse(
                """{"output1":{},"output2":[
                {"stck_bsop_date":"20261106","stck_cntg_hour":"093100","optn_prpr":"25001.5"},
                {"stck_bsop_date":"20261106","stck_cntg_hour":"093000","optn_prpr":"25000.0"},
                {"stck_bsop_date":"","stck_cntg_hour":"x","optn_prpr":"1"}]}""",
            ),
        )
        val rows = client().indexMinuteChart("NDX")
        server.takeRequest()
        val req = server.takeRequest()
        assertEquals("FHKST03030200", req.getHeader("tr_id"))
        assertEquals("NDX", req.requestUrl!!.queryParameter("FID_INPUT_ISCD"))
        assertEquals("0", req.requestUrl!!.queryParameter("FID_HOUR_CLS_CODE"))
        assertEquals(listOf(LocalTime.of(9, 30), LocalTime.of(9, 31)), rows.map { it.time })
        assertEquals(0, BigDecimal("25001.5").compareTo(rows.last().price))
    }

    @Test
    fun disabledWithoutKeysAndMakesNoCalls() {
        val c = client("")
        assertFalse(c.enabled)
        assertFailsWith<IllegalStateException> { fetch(c) }
        assertEquals(0, server.requestCount)
    }

    private companion object {
        val DAILY =
            """{"output1":{"ovrs_nmix_prpr":"6850.50","ovrs_nmix_prdy_vrss":"12.30","prdy_vrss_sign":"5","prdy_ctrt":"0.18",
            "ovrs_nmix_prdy_clpr":"6862.80","hts_kor_isnm":"S&P500"},
            "output2":[{"stck_bsop_date":"20261106","ovrs_nmix_prpr":"6850.50"},{"stck_bsop_date":"20261105","ovrs_nmix_prpr":"6862.80"}]}"""
    }
}
