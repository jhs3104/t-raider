package com.traid.support.kis

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.http.HttpFailures
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 현재 시세 머리. changeRate는 소수 비율(0.0084 = 0.84%)이고 하락이면 change와 changeRate가 음수다. */
data class KisQuoteHead(
    val price: BigDecimal,
    val change: BigDecimal?,
    val changeRate: BigDecimal?,
)

data class KisDailyRow(
    val date: LocalDate,
    val close: BigDecimal,
)

data class KisMinuteRow(
    val date: LocalDate,
    val time: LocalTime,
    val price: BigDecimal,
)

/** 기간별 시세. rows는 오래된 날짜부터. */
data class KisDailyChart(
    val head: KisQuoteHead,
    val rows: List<KisDailyRow>,
)

/**
 * 한국투자증권 해외지수·원자재·금리 시세(읽기 전용 GET). 접근 토큰은 메모리에 두고 만료 10분 전까지 재사용한다.
 * 토큰은 1분에 한 번만 새로 발급되므로 발급 시도 사이에 60초를 두고, 발급은 하나의 잠금 안에서만 한다.
 * 예외 메시지에는 경로와 상태 코드만 담고 키·토큰·원본 예외는 담지 않는다.
 */
class KisRestClient(
    private val props: TraidProperties.Kis,
    private val http: RestClient,
    private val clock: Clock,
) {
    private val lock = Any()
    private var token: String? = null
    private var tokenExpiresAt: Instant = Instant.EPOCH
    private var lastIssueAttempt: Instant? = null

    val enabled: Boolean get() = props.enabled

    fun dailyChart(
        marketDiv: String,
        code: String,
        from: LocalDate,
        to: LocalDate,
    ): KisDailyChart {
        val root =
            get(
                DAILY_PATH,
                DAILY_TR_ID,
                mapOf(
                    "FID_COND_MRKT_DIV_CODE" to marketDiv,
                    "FID_INPUT_ISCD" to code,
                    "FID_INPUT_DATE_1" to from.format(DATE),
                    "FID_INPUT_DATE_2" to to.format(DATE),
                    "FID_PERIOD_DIV_CODE" to "D",
                ),
            )
        val head = parseHead(root.path("output1")) ?: throw IllegalStateException("한투 응답 오류: $DAILY_PATH 현재가 없음")
        val rows =
            root
                .path("output2")
                .mapNotNull { row ->
                    val date = parseDate(row.text("stck_bsop_date"))
                    val close = row.text("ovrs_nmix_prpr").toDecimalOrNull()
                    if (date == null || close == null) null else KisDailyRow(date, close)
                }.sortedBy { it.date }
        return KisDailyChart(head, rows)
    }

    /** 정규장 분봉. 시각은 거래소 현지 시각으로 추정한다. 오래된 것부터. */
    fun indexMinuteChart(code: String): List<KisMinuteRow> {
        val root =
            get(
                MINUTE_PATH,
                MINUTE_TR_ID,
                mapOf(
                    "FID_COND_MRKT_DIV_CODE" to "N",
                    "FID_INPUT_ISCD" to code,
                    "FID_HOUR_CLS_CODE" to "0",
                    "FID_PW_DATA_INCU_YN" to "Y",
                ),
            )
        return root
            .path("output2")
            .mapNotNull { row ->
                val date = parseDate(row.text("stck_bsop_date"))
                val time = parseTime(row.text("stck_cntg_hour"))
                val price = row.text("optn_prpr").toDecimalOrNull()
                if (date == null || time == null || price == null) null else KisMinuteRow(date, time, price)
            }.sortedWith(compareBy({ it.date }, { it.time }))
    }

    private fun get(
        path: String,
        trId: String,
        query: Map<String, String>,
    ): JsonNode {
        KisOrderPathGuard.check(path)
        check(props.enabled) { "한투 키가 설정되지 않았다" }
        val body =
            try {
                send(path, trId, query, accessToken())
            } catch (e: Unauthorized) {
                // 서버가 토큰을 거부했다. 버리고 한 번만 다시 시도한다.
                dropToken()
                try {
                    send(path, trId, query, accessToken())
                } catch (again: Unauthorized) {
                    dropToken()
                    throw IllegalStateException("한투 요청 실패: $path status=401")
                }
            }
        return HttpFailures.parseJson(body, "한투 응답 없음: $path")
    }

    private fun send(
        path: String,
        trId: String,
        query: Map<String, String>,
        token: String,
    ): String? =
        HttpFailures.redacted("한투 요청 실패: $path") {
            http
                .get()
                .uri { b ->
                    b.path(path)
                    query.forEach { (k, v) -> b.queryParam(k, v) }
                    b.build()
                }.header("authorization", "Bearer $token")
                .header("appkey", props.appKey)
                .header("appsecret", props.appSecret)
                .header("tr_id", trId)
                .header("custtype", "P")
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .onStatus({ it.value() == 401 }, { _, _ -> throw Unauthorized() })
                .body(String::class.java)
        }

    private fun dropToken() =
        synchronized(lock) {
            token = null
            tokenExpiresAt = Instant.EPOCH
        }

    private fun accessToken(): String =
        synchronized(lock) {
            val now = clock.instant()
            token?.takeIf { now.isBefore(tokenExpiresAt.minus(REFRESH_MARGIN)) }?.let { return it }
            lastIssueAttempt?.let {
                check(!now.isBefore(it.plus(ISSUE_INTERVAL))) { "한투 토큰은 1분에 한 번만 발급된다" }
            }
            lastIssueAttempt = now
            issue(now)
        }

    private fun issue(now: Instant): String {
        KisOrderPathGuard.check(TOKEN_PATH)
        val request =
            HttpClients.json.writeValueAsString(
                mapOf("grant_type" to "client_credentials", "appkey" to props.appKey, "appsecret" to props.appSecret),
            )
        val body =
            HttpFailures.redacted("한투 요청 실패: $TOKEN_PATH") {
                http
                    .post()
                    .uri(TOKEN_PATH)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .retrieve()
                    .body(String::class.java)
            }
        val root =
            try {
                HttpFailures.parseJson(body, "한투 요청 실패: $TOKEN_PATH 응답 없음")
            } catch (e: RuntimeException) {
                throw IllegalStateException("한투 요청 실패: $TOKEN_PATH 응답 해석 불가")
            }
        val issued = root.path("access_token").asString("").takeIf { it.isNotBlank() }
        issued ?: throw IllegalStateException("한투 요청 실패: $TOKEN_PATH 토큰 없음")
        token = issued
        tokenExpiresAt = parseExpiry(root, now)
        return issued
    }

    private fun parseExpiry(
        root: JsonNode,
        now: Instant,
    ): Instant {
        val expired = root.path("access_token_token_expired").asString("")
        val parsed =
            try {
                LocalDateTime.parse(expired, EXPIRY_FORMAT).atZone(KST).toInstant()
            } catch (e: RuntimeException) {
                null
            }
        if (parsed != null) return parsed
        val seconds = root.path("expires_in").asLong(DEFAULT_TTL_SECONDS)
        return now.plusSeconds(seconds)
    }

    private fun parseHead(output1: JsonNode): KisQuoteHead? {
        val price = output1.text("ovrs_nmix_prpr").toDecimalOrNull() ?: return null
        val falling = output1.text("prdy_vrss_sign") in FALLING_SIGNS
        return KisQuoteHead(
            price = price,
            change = output1.text("ovrs_nmix_prdy_vrss").toDecimalOrNull()?.signed(falling),
            // prdy_ctrt는 % 단위다.
            changeRate =
                output1
                    .text("prdy_ctrt")
                    .toDecimalOrNull()
                    ?.movePointLeft(2)
                    ?.signed(falling),
        )
    }

    private fun JsonNode.text(field: String): String = path(field).asString("").trim()

    private fun String.toDecimalOrNull(): BigDecimal? = takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it) }.getOrNull() }

    private fun BigDecimal.signed(falling: Boolean) = if (falling && signum() > 0) negate() else this

    private fun parseDate(raw: String): LocalDate? = runCatching { LocalDate.parse(raw, DATE) }.getOrNull()

    private fun parseTime(raw: String): LocalTime? = runCatching { LocalTime.parse(raw.padStart(TIME_LENGTH, '0'), TIME) }.getOrNull()

    private class Unauthorized : RuntimeException()

    private companion object {
        const val TOKEN_PATH = "/oauth2/tokenP"
        const val DAILY_PATH = "/uapi/overseas-price/v1/quotations/inquire-daily-chartprice"
        const val DAILY_TR_ID = "FHKST03030100"
        const val MINUTE_PATH = "/uapi/overseas-price/v1/quotations/inquire-time-indexchartprice"
        const val MINUTE_TR_ID = "FHKST03030200"
        const val DEFAULT_TTL_SECONDS = 86400L
        const val TIME_LENGTH = 6
        val REFRESH_MARGIN: Duration = Duration.ofMinutes(10)
        val ISSUE_INTERVAL: Duration = Duration.ofSeconds(60)
        val FALLING_SIGNS = setOf("4", "5")
        val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmmss")
        val EXPIRY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
