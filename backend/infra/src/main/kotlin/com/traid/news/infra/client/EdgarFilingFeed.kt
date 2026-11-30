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
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * SEC EDGAR 제출 목록. 미국 종목 대상만 보고, 관심 양식(8-K, 10-Q, 10-K, 6-K, 20-F)만 남긴다.
 * User-Agent(SEC_USER_AGENT)가 비어 있으면 꺼진 상태다.
 */
@Component
@Profile("!fake")
class EdgarFilingFeed(
    private val config: TraidProperties.Sec,
    private val directory: EdgarCikDirectory,
    private val http: EdgarHttp,
) : ArticleFeed {
    @Autowired
    constructor(props: TraidProperties, directory: EdgarCikDirectory, http: EdgarHttp) : this(props.sec, directory, http)

    private val log = LoggerFactory.getLogger(EdgarFilingFeed::class.java)

    override val sourceType = SourceType.EDGAR
    override val enabled: Boolean get() = config.enabled

    override fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult {
        if (!enabled) return FeedResult(emptyList(), emptyList())
        val priorityByTicker = LinkedHashMap<String, TargetPriority>()
        for (t in targets) {
            val symbol = t.symbol ?: continue
            if (t.market != Market.US) continue
            priorityByTicker.merge(symbol.value, t.priority) { a, b -> if (a.ordinal <= b.ordinal) a else b }
        }
        val items = mutableListOf<RawArticle>()
        // SEC 제출 목록(submissions JSON)은 접수보다 늦게 갱신될 수 있다. 지난 수집 이후 접수분만 보면 늦게 올라온 공시를 영영 놓치므로
        // 하루를 겹쳐 본다. 이미 받은 공시는 외부 키(접수 번호)로 수집 단계에서 걸러진다.
        val since = from.minus(OVERLAP)
        var requested = 0
        var inWindow = 0
        for ((ticker, priority) in priorityByTicker) {
            val cik = directory.cikFor(ticker)
            if (cik == null) {
                log.info("No CIK for {}; skipped", ticker)
                continue
            }
            requested++
            val body =
                try {
                    http.get("${config.dataBaseUrl.trimEnd('/')}/submissions/CIK${cik.toString().padStart(CIK_WIDTH, '0')}.json")
                } catch (e: HttpClientErrorException.NotFound) {
                    log.warn("Submissions not found for {} (CIK {})", ticker, cik)
                    continue
                }
            val recent =
                HttpClients.json
                    .readTree(body)
                    .path("filings")
                    .path("recent")
            for (i in 0 until recent.path("accessionNumber").size()) {
                val form = recent.path("form").path(i).asString("")
                if (form !in FORMS) continue
                val accepted =
                    acceptedAt(recent.path("acceptanceDateTime").path(i).asString(""), recent.path("filingDate").path(i).asString(""))
                if (accepted == null || accepted < since || accepted > to) continue
                inWindow++
                val accession = recent.path("accessionNumber").path(i).asString("")
                val document = recent.path("primaryDocument").path(i).asString("")
                val description =
                    recent
                        .path("primaryDocDescription")
                        .path(i)
                        .asString("")
                        .trim()
                items +=
                    RawArticle(
                        sourceType = SourceType.EDGAR,
                        externalKey = ExternalKeys.ofEdgar(accession),
                        kind = ArticleKind.DISCLOSURE,
                        title = "[$ticker] $form $description".trim(),
                        summary = description.ifEmpty { form },
                        url = "$ARCHIVE/$cik/${accession.replace("-", "")}/$document",
                        publisher = "SEC EDGAR",
                        publishedAt = accepted,
                        symbols = setOf(Symbol(ticker)),
                        market = Market.US,
                        language = Language.EN,
                        targetPriority = priority,
                    )
            }
        }
        // 값 없이 건수만 남긴다(수집이 0건일 때 원인 확인용).
        log.info("EDGAR targets={} requested={} filingsInWindow={} items={}", priorityByTicker.size, requested, inWindow, items.size)
        return FeedResult(items, emptyList())
    }

    private fun acceptedAt(
        acceptance: String,
        filingDate: String,
    ): Instant? =
        runCatching { Instant.parse(acceptance) }.getOrNull()
            ?: runCatching { LocalDate.parse(filingDate).atStartOfDay(NEW_YORK).toInstant() }.getOrNull()

    private companion object {
        const val CIK_WIDTH = 10
        val OVERLAP: java.time.Duration = java.time.Duration.ofDays(1)
        const val ARCHIVE = "https://www.sec.gov/Archives/edgar/data"
        val FORMS = setOf("8-K", "10-Q", "10-K", "6-K", "20-F")
        val NEW_YORK: ZoneId = Market.US.zone()
    }
}
