package com.traid.news.infra.client

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.FeedResult
import com.traid.news.command.application.RawArticle
import com.traid.news.command.application.TruncatedQuery
import com.traid.news.command.domain.service.ExternalKeys
import com.traid.news.command.domain.service.HtmlText
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.infra.adapter.NewsTargetPriorities
import com.traid.news.infra.file.NewsRelevance
import com.traid.support.kis.KisNewsPage
import com.traid.support.kis.KisNewsRow
import com.traid.support.kis.KisRestClient
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 한투 국내 종합 시황·공시 제목. 전체 시장의 최신 제목을 from까지 쪽을 넘겨 가며 받는다.
 * 원문 링크는 없다(url은 빈 문자열). 쪽 수 상한까지 가도 from에 닿지 못하면 누락 구간으로 돌려준다.
 */
@Component
@Profile("!fake")
class KisDomesticNewsFeed(
    private val kis: KisRestClient,
    private val maxPages: Int = KisNewsPaging.MAX_PAGES,
    private val relevance: NewsRelevance = NewsRelevance.default(),
) : ArticleFeed {
    private val log = LoggerFactory.getLogger(KisDomesticNewsFeed::class.java)
    override val sourceType = SourceType.KIS_NEWS_KR
    override val enabled: Boolean get() = kis.enabled

    override fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult =
        KisNewsPaging
            .collect(from, maxPages, "kis-kr", to) { last, continuation ->
                kis.domesticNews(
                    last?.let { DATE.format(it.atZone(KST)) }.orEmpty(),
                    last?.let { HOUR.format(it.atZone(KST)) }.orEmpty(),
                    continuation,
                )
            }.let { (rows, truncated) ->
                val names = relevance.names()
                val kept = rows.filter { relevance.keep(HtmlText.clean(it.title), it.symbols.filter(KR_CODE::matches), names) }
                // 제목은 로그에 남기지 않는다. 분류 코드(news_lrdv_code)별 건수만 남긴다.
                val codes = rows.groupingBy { it.lrdvCode.ifEmpty { "-" } }.eachCount().toSortedMap()
                log.info(
                    "KIS domestic news: fetched={} kept={} dropped={} lrdvCodes={}",
                    rows.size,
                    kept.size,
                    rows.size - kept.size,
                    codes,
                )
                FeedResult(kept.map { it.toRaw(targets) }, truncated)
            }

    private fun KisNewsRow.toRaw(targets: List<CollectionTarget>): RawArticle {
        val parsed = symbols.mapNotNull { code -> if (KR_CODE.matches(code)) Symbol(code) else null }.toCollection(linkedSetOf())
        return RawArticle(
            sourceType = sourceType,
            externalKey = ExternalKeys.ofKis("kr", key),
            kind = ArticleKind.NEWS,
            title = HtmlText.clean(title),
            summary = "",
            url = "",
            publisher = publisher,
            publishedAt = publishedAt,
            symbols = parsed,
            market = Market.KR,
            language = Language.KO,
            targetPriority = NewsTargetPriorities.of(parsed, targets),
        )
    }

    private companion object {
        val KR_CODE = Regex("^[0-9A-Z]{6}$")
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmmss")
    }
}

/** 한투 해외뉴스 종합 제목(미국). 제목 언어는 한국어로 본다(실키로 확인). */
@Component
@Profile("!fake")
class KisOverseasNewsFeed(
    private val kis: KisRestClient,
    private val maxPages: Int = KisNewsPaging.MAX_PAGES,
) : ArticleFeed {
    override val sourceType = SourceType.KIS_NEWS_US
    override val enabled: Boolean get() = kis.enabled

    override fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult {
        var cts = ""
        val (rows, truncated) =
            KisNewsPaging.collect(from, maxPages, "kis-us", to) { last, continuation ->
                val page =
                    kis.overseasNews(
                        "US",
                        last?.let { DATE.format(it.atZone(KST)) }.orEmpty(),
                        last?.let { HOUR.format(it.atZone(KST)) }.orEmpty(),
                        cts,
                        continuation,
                    )
                cts = page.cts
                page
            }
        return FeedResult(rows.map { it.toRaw(targets) }, truncated)
    }

    private fun KisNewsRow.toRaw(targets: List<CollectionTarget>): RawArticle {
        val parsed = symbols.mapNotNull { runCatching { Symbol(it) }.getOrNull() }.toCollection(linkedSetOf())
        return RawArticle(
            sourceType = sourceType,
            externalKey = ExternalKeys.ofKis("us", key),
            kind = ArticleKind.NEWS,
            title = HtmlText.clean(title),
            summary = "",
            url = "",
            publisher = publisher,
            publishedAt = publishedAt,
            symbols = parsed,
            market = Market.US,
            language = Language.KO,
            targetPriority = NewsTargetPriorities.of(parsed, targets),
        )
    }

    private companion object {
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
        val DATE: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        val HOUR: DateTimeFormatter = DateTimeFormatter.ofPattern("HHmmss")
    }
}

internal object KisNewsPaging {
    const val MAX_PAGES = 20

    /** 쪽을 넘기며 from 이후 제목을 모은다. fetchPage(직전 쪽의 가장 오래된 시각, 이어받기 여부). */
    fun collect(
        from: Instant,
        maxPages: Int,
        label: String,
        to: Instant,
        fetchPage: (Instant?, Boolean) -> KisNewsPage,
    ): Pair<List<KisNewsRow>, List<TruncatedQuery>> {
        val out = mutableListOf<KisNewsRow>()
        var oldest: Instant? = null
        var pages = 0
        while (pages < maxPages) {
            val page = fetchPage(oldest, oldest != null)
            pages++
            var reachedFrom = false
            for (row in page.rows) {
                oldest = if (oldest == null || row.publishedAt < oldest) row.publishedAt else oldest
                if (row.publishedAt < from) {
                    reachedFrom = true
                } else {
                    out += row
                }
            }
            if (reachedFrom || !page.hasMore || page.rows.isEmpty()) return out to emptyList()
        }
        return out to listOf(TruncatedQuery(label, oldest ?: to))
    }
}
