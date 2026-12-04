package com.traid.support.dart

import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.http.HttpFailures
import com.traid.support.http.trimmedText
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** `list.json`의 한 줄. [rceptDt]는 `YYYYMMDD` 그대로이고 시각은 없다. 비상장 회사는 [stockCode]가 빈 문자열이다. */
data class DartListRow(
    val corpCls: String,
    val corpName: String,
    val corpCode: String,
    val stockCode: String,
    val reportName: String,
    val rceptNo: String,
    val rceptDt: String,
)

/** [status] `000` 정상, `013` 조회된 데이터 없음, 그 밖은 오류다. */
data class DartListPage(
    val status: String,
    val message: String,
    val totalPage: Int,
    val rows: List<DartListRow>,
)

/** DART 공시 목록(`GET /api/list.json`). 회사 코드 없이 부르면 한 번에 최대 3개월이다. 뉴스 수집과 공시 신호 측정(ADR-0034)이 같이 쓴다. */
class DartListClient(
    private val config: TraidProperties.Dart,
) {
    private val client = HttpClients.restClient(config.baseUrl)

    val enabled: Boolean get() = config.enabled

    /** crtfc_key가 URL에 들어가므로 원본 예외를 달지 않는다. 본문이 비면 null이다. */
    fun page(
        from: LocalDate,
        to: LocalDate,
        pageNo: Int,
        pageCount: Int = PAGE_COUNT,
    ): DartListPage? =
        HttpFailures
            .redacted("DART request failed:") {
                client
                    .get()
                    .uri(
                        "/api/list.json?crtfc_key={k}&bgn_de={b}&end_de={e}&page_no={p}&page_count={c}",
                        config.apiKey,
                        from.format(DATE),
                        to.format(DATE),
                        pageNo,
                        pageCount,
                    ).retrieve()
                    .body(String::class.java)
            }?.let { body ->
                val root = HttpClients.json.readTree(body)
                DartListPage(
                    status = root.path("status").asString(""),
                    message = root.path("message").asString(""),
                    totalPage = root.path("total_page").asInt(1),
                    rows =
                        root.path("list").values().map { row ->
                            DartListRow(
                                corpCls = row.trimmedText("corp_cls"),
                                corpName = row.trimmedText("corp_name"),
                                corpCode = row.trimmedText("corp_code"),
                                stockCode = row.trimmedText("stock_code"),
                                reportName = row.trimmedText("report_nm"),
                                rceptNo = row.trimmedText("rcept_no"),
                                rceptDt = row.trimmedText("rcept_dt"),
                            )
                        },
                )
            }

    companion object {
        const val PAGE_COUNT = 100
        val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
    }
}
