package com.traid.support.kis

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.http.HttpFailures
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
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

/** 뉴스 제목 한 건. 원문 링크는 없다. symbols는 응답 그대로의 비어 있지 않은 종목 코드. */
data class KisNewsRow(
    val key: String,
    val title: String,
    val publisher: String?,
    val publishedAt: Instant,
    val symbols: List<String>,
    /** news_lrdv_code. 뜻이 문서화되어 있지 않아 진단 집계에만 쓴다. 해외는 빈 문자열. */
    val lrdvCode: String = "",
)

/** 뉴스 제목 한 쪽(최신순). hasMore는 응답 헤더 tr_cont가 M·F일 때 true. */
data class KisNewsPage(
    val rows: List<KisNewsRow>,
    val hasMore: Boolean,
    val cts: String = "",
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
    private val paceLock = Any()
    private var lastRequestNanos = 0L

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
            ).body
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
            ).body
        return root
            .path("output2")
            .mapNotNull { row ->
                val date = parseDate(row.text("stck_bsop_date"))
                val time = parseTime(row.text("stck_cntg_hour"))
                val price = row.text("optn_prpr").toDecimalOrNull()
                if (date == null || time == null || price == null) null else KisMinuteRow(date, time, price)
            }.sortedWith(compareBy({ it.date }, { it.time }))
    }

    /**
     * 국내 종합 시황·공시 제목(FHKST01011800). 종목 필터 없이 전체 시장의 최신 제목을 최신순으로 준다.
     * 다음 쪽은 직전 쪽의 가장 오래된 작성 시각을 date·hour(YYYYMMDD, HHMMSS)로 넘기고 continuation=true로 부른다. 실키로 확인 필요.
     */
    fun domesticNews(
        date: String = "",
        hour: String = "",
        continuation: Boolean = false,
    ): KisNewsPage {
        val reply =
            get(
                DOMESTIC_NEWS_PATH,
                DOMESTIC_NEWS_TR_ID,
                mapOf(
                    "FID_NEWS_OFER_ENTP_CODE" to "",
                    "FID_COND_MRKT_CLS_CODE" to "",
                    "FID_INPUT_ISCD" to "",
                    "FID_TITL_CNTT" to "",
                    "FID_INPUT_DATE_1" to date,
                    "FID_INPUT_HOUR_1" to hour,
                    "FID_RANK_SORT_CLS_CODE" to "",
                    "FID_INPUT_SRNO" to "",
                ),
                continuation,
            )
        val rows =
            reply.body.path("output").mapNotNull { row ->
                val key = row.text("cntt_usiq_srno")
                val title = row.text("hts_pbnt_titl_cntt")
                val at = parseKst(row.text("data_dt"), row.text("data_tm"))
                if (key.isEmpty() || title.isEmpty() || at == null) {
                    null
                } else {
                    KisNewsRow(
                        key = key,
                        title = title,
                        publisher = row.text("dorg").ifEmpty { null },
                        publishedAt = at,
                        symbols = (1..DOMESTIC_ISCD_COUNT).map { row.text("iscd$it") }.filter { it.isNotEmpty() },
                        lrdvCode = row.text("news_lrdv_code"),
                    )
                }
            }
        return KisNewsPage(rows, reply.hasMore, reply.body.text("cts"))
    }

    /**
     * 해외뉴스 종합 제목(HHPSTH60100C1). nation으로 US를 주면 미국 뉴스. 응답 행 배열의 이름은 문서에 없어 outblock1·output 순으로 찾는다. 실키로 확인 필요.
     * 다음 쪽은 직전 쪽의 가장 오래된 작성 시각과 응답의 cts(있으면)를 넘긴다.
     */
    fun overseasNews(
        nation: String,
        date: String = "",
        time: String = "",
        cts: String = "",
        continuation: Boolean = false,
    ): KisNewsPage {
        val reply =
            get(
                OVERSEAS_NEWS_PATH,
                OVERSEAS_NEWS_TR_ID,
                mapOf(
                    "INFO_GB" to "",
                    "CLASS_CD" to "",
                    "NATION_CD" to nation,
                    "EXCHANGE_CD" to "",
                    "SYMB" to "",
                    "DATA_DT" to date,
                    "DATA_TM" to time,
                    "CTS" to cts,
                ),
                continuation,
            )
        val array =
            listOf("outblock1", "output").map { reply.body.path(it) }.firstOrNull { it.isArray }
                ?: return KisNewsPage(emptyList(), false, "")
        val rows =
            array.mapNotNull { row ->
                val key = row.text("news_key")
                val title = row.text("title")
                val at = parseKst(row.text("data_dt"), row.text("data_tm"))
                if (key.isEmpty() || title.isEmpty() || at == null) {
                    null
                } else {
                    KisNewsRow(
                        key = key,
                        title = title,
                        publisher = row.text("source").ifEmpty { null },
                        publishedAt = at,
                        symbols = listOf(row.text("symb")).filter { it.isNotEmpty() },
                    )
                }
            }
        return KisNewsPage(rows, reply.hasMore, reply.body.text("cts").ifEmpty { reply.body.path("outblock1").text("cts") })
    }

    private class Reply(
        val body: JsonNode,
        val hasMore: Boolean,
    )

    private fun get(
        path: String,
        trId: String,
        query: Map<String, String>,
        continuation: Boolean = false,
    ): Reply {
        KisOrderPathGuard.check(path)
        check(props.enabled) { "한투 키가 설정되지 않았다" }
        val response =
            try {
                send(path, trId, query, accessToken(), continuation)
            } catch (e: Unauthorized) {
                // 서버가 토큰을 거부했다. 버리고 한 번만 다시 시도한다.
                dropToken()
                try {
                    send(path, trId, query, accessToken(), continuation)
                } catch (again: Unauthorized) {
                    dropToken()
                    throw IllegalStateException("한투 요청 실패: $path status=401")
                }
            }
        val trCont =
            response.headers
                .getFirst("tr_cont")
                ?.trim()
                .orEmpty()
        return Reply(HttpFailures.parseJson(response.body, "한투 응답 없음: $path"), trCont == "M" || trCont == "F")
    }

    /** 초당 건수 제한(EGW00201)에 걸리면 잠시 쉬고 한 번만 다시 보낸다. */
    private fun send(
        path: String,
        trId: String,
        query: Map<String, String>,
        token: String,
        continuation: Boolean,
    ): ResponseEntity<String> =
        try {
            sendOnce(path, trId, query, token, continuation)
        } catch (e: RateLimited) {
            sleep(props.rateLimitBackoff)
            try {
                sendOnce(path, trId, query, token, continuation)
            } catch (again: RateLimited) {
                throw IllegalStateException(again.message)
            }
        }

    /** 요청 사이에 minRequestInterval을 둔다. 여러 스레드가 같이 불러도 한 줄로 선다. */
    private fun pace() {
        val interval = props.minRequestInterval.toNanos()
        if (interval <= 0) return
        synchronized(paceLock) {
            val wait = lastRequestNanos + interval - System.nanoTime()
            if (lastRequestNanos != 0L && wait > 0) sleep(Duration.ofNanos(wait))
            lastRequestNanos = System.nanoTime()
        }
    }

    private fun sleep(d: Duration) {
        if (!d.isZero && !d.isNegative) Thread.sleep(d.toMillis(), d.toNanosPart() % NANOS_PER_MILLI)
    }

    private fun sendOnce(
        path: String,
        trId: String,
        query: Map<String, String>,
        token: String,
        continuation: Boolean,
    ): ResponseEntity<String> =
        HttpFailures.redacted("한투 요청 실패: $path") {
            pace()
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
                .also { if (continuation) it.header("tr_cont", "N") }
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .onStatus({ it.value() == 401 }, { _, _ -> throw Unauthorized() })
                .onStatus({ it.isError }, { _, res ->
                    val (code, message) = kisError(res.body.readAllBytes())
                    val text = "한투 요청 실패: $path status=${res.statusCode.value()} msg_cd=$code msg1=$message"
                    throw if (code == RATE_LIMIT_CODE) RateLimited(text) else IllegalStateException(text)
                })
                .toEntity(String::class.java)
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
        // 코드가 틀려도 한투는 오류 대신 0을 줄 때가 있다(금 NYGOLD). 0 이하는 값 없음으로 보고 대체 출처로 넘긴다.
        val price = output1.text("ovrs_nmix_prpr").toDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return null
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

    /**
     * 오류 응답에서 한투 오류 코드(msg_cd)와 메시지(msg1)만 꺼낸다. 본문의 다른 필드는 담지 않는다.
     * msg1은 외부 문자열이라 제어 문자를 지우고, 혹시 키·시크릿을 되풀이하면 가린다.
     */
    private fun kisError(body: ByteArray): Pair<String, String> =
        runCatching {
            val root = HttpClients.json.readTree(body)
            safe(root.text("msg_cd")) to safe(root.text("msg1"))
        }.getOrDefault("?" to "?")

    private fun safe(raw: String): String {
        var s = raw.replace(CONTROL_CHARS, " ")
        listOf(props.appKey, props.appSecret).filter { it.isNotBlank() }.forEach { s = s.replace(it, "***") }
        return s.take(MESSAGE_MAX)
    }

    private fun JsonNode.text(field: String): String = path(field).asString("").trim()

    private fun String.toDecimalOrNull(): BigDecimal? = takeIf { it.isNotEmpty() }?.let { runCatching { BigDecimal(it) }.getOrNull() }

    private fun BigDecimal.signed(falling: Boolean) = if (falling && signum() > 0) negate() else this

    private fun parseKst(
        date: String,
        time: String,
    ): Instant? {
        val d = parseDate(date) ?: return null
        val t = parseTime(time) ?: return null
        return d.atTime(t).atZone(KST).toInstant()
    }

    private fun parseDate(raw: String): LocalDate? = runCatching { LocalDate.parse(raw, DATE) }.getOrNull()

    private fun parseTime(raw: String): LocalTime? = runCatching { LocalTime.parse(raw.padStart(TIME_LENGTH, '0'), TIME) }.getOrNull()

    private class Unauthorized : RuntimeException()

    private class RateLimited(
        message: String,
    ) : RuntimeException(message)

    private companion object {
        const val TOKEN_PATH = "/oauth2/tokenP"
        const val DAILY_PATH = "/uapi/overseas-price/v1/quotations/inquire-daily-chartprice"
        const val DAILY_TR_ID = "FHKST03030100"
        const val MINUTE_PATH = "/uapi/overseas-price/v1/quotations/inquire-time-indexchartprice"
        const val MINUTE_TR_ID = "FHKST03030200"
        const val DOMESTIC_NEWS_PATH = "/uapi/domestic-stock/v1/quotations/news-title"
        const val DOMESTIC_NEWS_TR_ID = "FHKST01011800"
        const val DOMESTIC_ISCD_COUNT = 5
        const val OVERSEAS_NEWS_PATH = "/uapi/overseas-price/v1/quotations/news-title"
        const val OVERSEAS_NEWS_TR_ID = "HHPSTH60100C1"
        const val DEFAULT_TTL_SECONDS = 86400L
        const val TIME_LENGTH = 6
        const val MESSAGE_MAX = 100
        const val RATE_LIMIT_CODE = "EGW00201"
        const val NANOS_PER_MILLI = 1_000_000
        val CONTROL_CHARS = Regex("\\p{Cntrl}")
        val REFRESH_MARGIN: Duration = Duration.ofMinutes(10)
        val ISSUE_INTERVAL: Duration = Duration.ofSeconds(60)
        val FALLING_SIGNS = setOf("4", "5")
        val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmmss")
        val EXPIRY_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
