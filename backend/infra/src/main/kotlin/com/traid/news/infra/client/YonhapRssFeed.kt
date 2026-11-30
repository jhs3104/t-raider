package com.traid.news.infra.client

import com.traid.common.Market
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
import com.traid.news.command.domain.vo.TargetPriority
import com.traid.support.config.TraidProperties
import com.traid.support.http.HttpClients
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 연합뉴스 경제·마켓 RSS(키 없음). 원문 링크가 있는 기사다. 두 피드에 같은 기사가 겹치므로 링크로 한 번만 낸다.
 * 종목 태그가 없어 시장 전반 뉴스(MARKET_KEYWORD)로 둔다. 피드 가장 오래된 항목이 from보다 새로우면
 * 그 앞 구간을 못 본 것이므로 누락 구간으로 돌려준다.
 */
@Component
@Profile("!fake")
class YonhapRssFeed(
    private val config: TraidProperties.Yonhap,
    private val fetchXml: (
        String,
    ) -> String = { url ->
        HttpClients
            .restClient()
            .get()
            .uri(URI.create(url))
            .retrieve()
            .body(String::class.java)
            .orEmpty()
    },
) : ArticleFeed {
    @Autowired
    constructor(props: TraidProperties) : this(props.yonhap)

    override val sourceType = SourceType.YONHAP_RSS
    override val enabled: Boolean get() = config.enabled

    override fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult {
        val byKey = LinkedHashMap<String, RawArticle>()
        val truncated = mutableListOf<TruncatedQuery>()
        for (url in config.urls) {
            val items = parse(fetchXml(url))
            val oldest = items.minOfOrNull { it.publishedAt }
            if (oldest != null && oldest >= from) truncated += TruncatedQuery(url, oldest)
            for (item in items) {
                if (item.publishedAt < from) continue
                byKey.putIfAbsent(item.externalKey.value, item)
            }
        }
        return FeedResult(byKey.values.toList(), truncated)
    }

    private fun parse(xml: String): List<RawArticle> {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val nodes = doc.getElementsByTagName("item")
        return (0 until nodes.length).mapNotNull { i ->
            val item = nodes.item(i) as Element

            fun text(tag: String) =
                item
                    .getElementsByTagName(tag)
                    .item(0)
                    ?.textContent
                    ?.trim()
                    .orEmpty()
            val link = text("link")
            val title = HtmlText.clean(text("title"))
            val published =
                runCatching {
                    ZonedDateTime
                        .parse(
                            text("pubDate"),
                            DateTimeFormatter.RFC_1123_DATE_TIME,
                        ).toInstant()
                }.getOrNull()
            if (link.isEmpty() || title.isEmpty() || published == null) {
                null
            } else {
                RawArticle(
                    sourceType = SourceType.YONHAP_RSS,
                    externalKey = ExternalKeys.ofUrl(link),
                    kind = ArticleKind.NEWS,
                    title = title,
                    summary = HtmlText.clean(text("description")),
                    url = link,
                    publisher = "연합뉴스",
                    publishedAt = published,
                    symbols = emptySet(),
                    market = Market.KR,
                    language = Language.KO,
                    targetPriority = TargetPriority.MARKET_KEYWORD,
                )
            }
        }
    }
}
