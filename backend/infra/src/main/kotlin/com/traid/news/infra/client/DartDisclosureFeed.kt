package com.traid.news.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.FeedResult
import com.traid.news.command.application.RawArticle
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import com.traid.support.config.TraidProperties
import com.traid.support.dart.DartListClient
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * DART 목록 API는 접수 시각 없이 접수 날짜(rcept_dt)만 준다.
 * 오늘 접수분의 publishedAt을 그날 00:00으로 두면 기준 가격이 공시 전 시가가 되어 미래를 보게 되므로, 처음 본 시각(to)을 쓴다.
 */
@Component
@Profile("!fake")
class DartDisclosureFeed(
    private val config: TraidProperties.Dart,
) : ArticleFeed {
    @Autowired
    constructor(props: TraidProperties) : this(props.dart)

    private val list = DartListClient(config)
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
            val result = list.page(fromDate, toDate, page) ?: break
            val status = result.status
            lastStatus = status
            when (status) {
                "000" -> Unit
                "013" -> {
                    log.info("DART {}..{}: no filings (status 013)", fromDate, toDate)
                    return FeedResult(emptyList(), emptyList())
                }
                else -> error("DART error status=$status message=${result.message}")
            }
            totalPages = result.totalPage
            for (row in result.rows) {
                rows++
                val code = row.stockCode
                val priority = priorityByCode[code] ?: continue
                val received = LocalDate.parse(row.rceptDt, DartListClient.DATE)
                val published = if (received == toDate) to else received.atStartOfDay(KST).toInstant()
                if (published < startOfFrom) continue
                val reportName = row.reportName
                val rceptNo = row.rceptNo
                items +=
                    RawArticle(
                        sourceType = SourceType.DART,
                        externalKey = ExternalKey.ofDart(rceptNo),
                        kind = ArticleKind.DISCLOSURE,
                        title = "[${row.corpName}] $reportName",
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

    private companion object {
        const val MAX_PAGES = 200
        val KST: ZoneId = Market.KR.zone()
    }
}
