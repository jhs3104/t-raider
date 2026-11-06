package com.traid.news.infra.naver

import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.FeedResult
import com.traid.news.command.application.RawArticle
import com.traid.news.command.application.TruncatedQuery
import com.traid.news.command.domain.ArticleKind
import com.traid.news.command.domain.CollectionTarget
import com.traid.news.command.domain.ExternalKeys
import com.traid.news.command.domain.HtmlText
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.SourceType
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * 네이버 검색 API(뉴스). 대상마다 검색어를 최신순으로 start=1,101,...,901까지 넘겨 본다.
 *
 * 하루 호출 수는 KST 날짜 기준으로 메모리에서 센다. 앱을 다시 띄우면 0으로 돌아간다(허용).
 * 상한에 닿으면 남은 대상은 이번 주기에서 빼고, 빈 구간으로 기록되도록 TruncatedQuery로 돌려준다.
 */
@Component
@Profile("!fake")
class NaverNewsFeed(
    private val config: TraidProperties.Naver,
    private val clock: Clock,
) : ArticleFeed {
    @Autowired
    constructor(props: TraidProperties, clock: Clock) : this(props.naver, clock)

    private val log = LoggerFactory.getLogger(NaverNewsFeed::class.java)
    private val client = HttpClients.restClient(config.baseUrl)

    private var countDay: LocalDate = LocalDate.MIN
    private var callsToday = 0

    override val sourceType = SourceType.NAVER_NEWS
    override val enabled: Boolean get() = config.enabled

    override fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult {
        val items = mutableListOf<RawArticle>()
        val truncated = mutableListOf<TruncatedQuery>()
        val ordered = targets.sortedBy { it.priority.ordinal }
        for ((i, target) in ordered.withIndex()) {
            if (!reserveCall()) {
                val rest = ordered.drop(i)
                log.warn("Naver daily call limit {} reached; deferring {} targets to the next run", config.dailyCallLimit, rest.size)
                rest.mapTo(truncated) { TruncatedQuery(it.query, to) }
                break
            }
            fetchQuery(target, from, items, truncated, firstCallReserved = true)
        }
        return FeedResult(items, truncated)
    }

    private fun fetchQuery(
        target: CollectionTarget,
        from: Instant,
        items: MutableList<RawArticle>,
        truncated: MutableList<TruncatedQuery>,
        firstCallReserved: Boolean,
    ) {
        var start = 1
        var reserved = firstCallReserved
        var oldest: Instant? = null
        while (true) {
            if (!reserved && !reserveCall()) {
                truncated += TruncatedQuery(target.query, oldest ?: from)
                return
            }
            reserved = false
            val body =
                client
                    .get()
                    .uri("/v1/search/news.json?query={q}&display={d}&start={s}&sort=date", target.query, PAGE_SIZE, start)
                    .header("X-Naver-Client-Id", config.clientId)
                    .header("X-Naver-Client-Secret", config.clientSecret)
                    .retrieve()
                    .body(String::class.java) ?: return
            val root = HttpClients.json.readTree(body)
            val page = root.path("items")
            val total = root.path("total").asInt(0)
            var reachedFrom = false
            var count = 0
            for (node in page) {
                count++
                val published = ZonedDateTime.parse(node.path("pubDate").asString(""), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
                oldest = published
                if (published < from) {
                    reachedFrom = true
                    break
                }
                items += toRaw(node, target, published)
            }
            if (reachedFrom || count < PAGE_SIZE || start + PAGE_SIZE - 1 >= total) return
            if (start + PAGE_SIZE > MAX_START) {
                truncated += TruncatedQuery(target.query, oldest ?: from)
                return
            }
            start += PAGE_SIZE
        }
    }

    private fun toRaw(
        node: JsonNode,
        target: CollectionTarget,
        published: Instant,
    ): RawArticle {
        val original = node.path("originallink").asString("").trim()
        val link = node.path("link").asString("").trim()
        val offered = original.ifEmpty { link }
        return RawArticle(
            sourceType = SourceType.NAVER_NEWS,
            externalKey = ExternalKeys.ofUrl(offered),
            kind = ArticleKind.NEWS,
            title = HtmlText.clean(node.path("title").asString("")),
            summary = HtmlText.clean(node.path("description").asString("")),
            url = offered,
            publisher = original.takeIf { it.isNotEmpty() }?.let { runCatching { URI(it).host }.getOrNull() },
            publishedAt = published,
            symbols = setOfNotNull(target.symbol),
            market = target.market,
            language = Language.KO,
            targetPriority = target.priority,
        )
    }

    @Synchronized
    private fun reserveCall(): Boolean {
        val today = LocalDate.now(clock.withZone(KST))
        if (today != countDay) {
            countDay = today
            callsToday = 0
        }
        if (callsToday >= config.dailyCallLimit) return false
        callsToday++
        return true
    }

    private companion object {
        const val PAGE_SIZE = 100
        const val MAX_START = 1000
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
