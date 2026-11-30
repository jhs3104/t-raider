package com.traid.news.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.FeedResult
import com.traid.news.command.application.RawArticle
import com.traid.news.command.domain.service.ExternalKeys
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.http.HttpFailures
import com.traid.support.http.trimmedText
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * DART 공시 목록. 기간 전체를 한 번에 받아(날짜 단위, Asia/Seoul) 수집 대상 종목 코드만 남긴다.
 * 목록 API는 접수 시각 없이 접수 날짜(rcept_dt)만 준다. 접수일이 이번 수집의 to와 같은 날(한국 시간)이면
 * publishedAt은 처음 본 시각인 to이고, 그보다 앞선 날짜는 그날 한국 시간 00:00이다.
 * 같은 날 00:00으로 두면 장중에 나온 공시의 기준 가격이 공시 전 시가가 되어 미래를 보게 된다.
 */
@Component
@Profile("!fake")
class DartDisclosureFeed(
    private val config: TraidProperties.Dart,
) : ArticleFeed {
    @Autowired
    constructor(props: TraidProperties) : this(props.dart)

    private val client = HttpClients.restClient(config.baseUrl)
    private val log = org.slf4j.LoggerFactory.getLogger(DartDisclosureFeed::class.java)

    override val sourceType = SourceType.DART
    override val enabled: Boolean get() = config.enabled

    override fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult {
        val priorityByCode = HashMap<String, TargetPriority>()
        for (t in targets) {
            val symbol = t.symbol ?: continue
            if (t.market != Market.KR) continue
            priorityByCode.merge(symbol.value, t.priority) { a, b -> if (a.ordinal <= b.ordinal) a else b }
        }
        if (priorityByCode.isEmpty()) {
            log.info("DART: no KR targets among {} targets", targets.size)
            return FeedResult(emptyList(), emptyList())
        }

        val fromDate = from.atZone(KST).toLocalDate()
        val toDate = to.atZone(KST).toLocalDate()
        val startOfFrom = fromDate.atStartOfDay(KST).toInstant()
        val items = mutableListOf<RawArticle>()
        var page = 1
        var totalPages = 1
        var rows = 0
        var lastStatus = ""
        while (page <= totalPages && page <= MAX_PAGES) {
            val root = requestPage(fromDate, toDate, page) ?: break
            val status = root.path("status").asString("")
            lastStatus = status
            when (status) {
                "000" -> Unit
                "013" -> {
                    log.info("DART {}..{}: no filings (status 013)", fromDate, toDate)
                    return FeedResult(emptyList(), emptyList())
                }
                else -> error("DART error status=$status message=${root.path("message").asString("")}")
            }
            totalPages = root.path("total_page").asInt(1)
            for (row in root.path("list")) {
                rows++
                val code = row.trimmedText("stock_code")
                val priority = priorityByCode[code] ?: continue
                val received = LocalDate.parse(row.path("rcept_dt").asString(""), DATE)
                val published = if (received == toDate) to else received.atStartOfDay(KST).toInstant()
                if (published < startOfFrom) continue
                val reportName = row.trimmedText("report_nm")
                val rceptNo = row.trimmedText("rcept_no")
                items +=
                    RawArticle(
                        sourceType = SourceType.DART,
                        externalKey = ExternalKeys.ofDart(rceptNo),
                        kind = ArticleKind.DISCLOSURE,
                        title = "[${row.trimmedText("corp_name")}] $reportName",
                        summary = reportName,
                        url = "https://dart.fss.or.kr/dsaf001/main.do?rcpNo=$rceptNo",
                        publisher = "DART",
                        publishedAt = published,
                        symbols = setOf(Symbol(code)),
                        market = Market.KR,
                        language = Language.KO,
                        targetPriority = priority,
                    )
            }
            page++
        }
        // 값·키 없이 건수만 남긴다(수집이 늘 0건이던 원인 확인용).
        log.info(
            "DART {}..{}: status={} pages={} rows={} matched={} targets={}",
            fromDate,
            toDate,
            lastStatus,
            totalPages,
            rows,
            items.size,
            priorityByCode.size,
        )
        return FeedResult(items, emptyList())
    }

    /** crtfc_key가 URL에 들어가므로, 실패 예외에는 URL이 담긴 원본 예외를 달지 않는다. */
    private fun requestPage(
        fromDate: LocalDate,
        toDate: LocalDate,
        page: Int,
    ): JsonNode? =
        HttpFailures.redacted("DART request failed:") {
            client
                .get()
                .uri(
                    "/api/list.json?crtfc_key={k}&bgn_de={b}&end_de={e}&page_no={p}&page_count={c}",
                    config.apiKey,
                    fromDate.format(DATE),
                    toDate.format(DATE),
                    page,
                    PAGE_COUNT,
                ).retrieve()
                .body(String::class.java)
                ?.let { HttpClients.json.readTree(it) }
        }

    private companion object {
        const val PAGE_COUNT = 100
        const val MAX_PAGES = 200
        val KST: ZoneId = Market.KR.zone()
        val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
    }
}
