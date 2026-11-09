package com.traid.news.infra.naver

import com.traid.common.Market
import com.traid.common.zone
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.CollectArticlesService
import com.traid.news.command.application.FeedResult
import com.traid.news.command.application.RawArticle
import com.traid.news.command.application.TruncatedQuery
import com.traid.news.command.domain.ArticleKind
import com.traid.news.command.domain.CollectionTarget
import com.traid.news.command.domain.ExternalKeys
import com.traid.news.command.domain.HtmlText
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.SourceType
import com.traid.news.command.domain.TargetPriority
import com.traid.news.infra.NewsFilters
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import com.traid.support.http.trimmedText
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * 네이버 검색 API(뉴스). 대상마다 검색어를 최신순으로 start=1,101,...,901까지 넘겨 본다.
 *
 * 하루 호출 수는 KST 날짜 기준으로 메모리에서 센다. 앱을 다시 띄우면 0으로 돌아간다(허용).
 * 실행마다 쓸 수 있는 호출 수는 NaverRationing.allowance로 나눈다(하루 한도 / 하루 실행 횟수, 오늘 남은 호출 이하).
 * 보유·관심·시장 키워드를 먼저 보고, 지수 구성 종목은 실행마다 이어서 돌아가며 본다(순번은 메모리에만 둔다).
 * 이번 실행에서 못 본 대상은 대상마다가 아니라 "rationed:<n> targets" 누락 구간 한 줄로 돌려준다.
 */
@Component
@Profile("!fake")
class NaverNewsFeed(
    private val config: TraidProperties.Naver,
    private val clock: Clock,
    private val interval: Duration = Duration.ofMinutes(10),
    private val filters: NewsFilters = NewsFilters.load(),
) : ArticleFeed {
    @Autowired
    constructor(props: TraidProperties, clock: Clock, filters: NewsFilters) : this(props.naver, clock, props.collection.interval, filters)

    private val log = LoggerFactory.getLogger(NaverNewsFeed::class.java)
    private val client = HttpClients.restClient(config.baseUrl)

    private var countDay: LocalDate = LocalDate.MIN
    private var callsToday = 0

    /** 다음 실행에서 처음 볼 지수 구성 종목의 자리. */
    private var indexOffset = 0

    override val sourceType = SourceType.NAVER_NEWS
    override val enabled: Boolean get() = config.enabled

    override fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult {
        val items = mutableListOf<RawArticle>()
        val truncated = mutableListOf<TruncatedQuery>()
        val allowance = NaverRationing.allowance(config.dailyCallLimit, interval, remainingToday())
        val run = RunBudget(allowance)
        val plan = NaverRationing.plan(targets, indexOffset)
        var visited = 0
        var membersVisited = 0
        for (target in plan) {
            if (!run.reserve()) break
            visited++
            if (target.priority == TargetPriority.INDEX_MEMBER) membersVisited++
            fetchQuery(target, from, items, truncated, run, firstCallReserved = true)
        }
        val members = plan.count { it.priority == TargetPriority.INDEX_MEMBER }
        if (members > 0) indexOffset = (indexOffset + membersVisited) % members
        val skipped = plan.size - visited
        if (skipped > 0) {
            log.info("Naver allowance {} calls this run; {} of {} targets wait for a later run", allowance, skipped, plan.size)
            truncated += TruncatedQuery("rationed:$skipped targets", to, CollectArticlesService.GAP_RATIONED)
        }
        if (run.dropped > 0) {
            log.info("Naver filter dropped {} of {} items this run", run.dropped, run.dropped + items.size)
        }
        return FeedResult(items, truncated)
    }

    /** 이번 실행의 허용량 안에서, 그리고 하루 한도 안에서만 호출을 잡는다. */
    private inner class RunBudget(
        private val allowance: Int,
    ) {
        private var used = 0

        /** 거름 규칙으로 버린 항목 수. */
        var dropped = 0

        fun reserve(): Boolean {
            if (used >= allowance || !reserveCall()) return false
            used++
            return true
        }
    }

    private fun fetchQuery(
        target: CollectionTarget,
        from: Instant,
        items: MutableList<RawArticle>,
        truncated: MutableList<TruncatedQuery>,
        run: RunBudget,
        firstCallReserved: Boolean,
    ) {
        var start = 1
        var reserved = firstCallReserved
        var oldest: Instant? = null
        while (true) {
            if (!reserved && !run.reserve()) {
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
                if (keeps(node, target)) items += toRaw(node, target, published) else run.dropped++
            }
            if (reachedFrom || count < PAGE_SIZE || start + PAGE_SIZE - 1 >= total) return
            if (start + PAGE_SIZE > MAX_START) {
                truncated += TruncatedQuery(target.query, oldest ?: from)
                return
            }
            start += PAGE_SIZE
        }
    }

    /** 연예·스포츠 호스트, 제목에 키워드가 없는 시장 키워드 기사, 연예 용어, 제목·요약에 종목이 없는 기사를 버린다. */
    private fun keeps(
        node: JsonNode,
        target: CollectionTarget,
    ): Boolean {
        if (filters.isBlockedUrl(node.trimmedText("link")) || filters.isBlockedUrl(node.trimmedText("originallink"))) return false
        val title = HtmlText.clean(node.path("title").asString(""))
        if (target.priority == TargetPriority.MARKET_KEYWORD) {
            return title.contains(target.query, ignoreCase = true) && !filters.hasEntertainmentTerm(title)
        }
        val symbol = target.symbol ?: return true
        val text = title + " " + HtmlText.clean(node.path("description").asString(""))
        return text.contains(target.query, ignoreCase = true) || text.contains(symbol.value, ignoreCase = true)
    }

    private fun toRaw(
        node: JsonNode,
        target: CollectionTarget,
        published: Instant,
    ): RawArticle {
        val original = node.trimmedText("originallink")
        val link = node.trimmedText("link")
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
        rollDay()
        if (callsToday >= config.dailyCallLimit) return false
        callsToday++
        return true
    }

    @Synchronized
    private fun remainingToday(): Int {
        rollDay()
        return (config.dailyCallLimit - callsToday).coerceAtLeast(0)
    }

    private fun rollDay() {
        val today = LocalDate.now(clock.withZone(KST))
        if (today != countDay) {
            countDay = today
            callsToday = 0
        }
    }

    private companion object {
        const val PAGE_SIZE = 100
        const val MAX_START = 1000
        val KST: ZoneId = Market.KR.zone()
    }
}
