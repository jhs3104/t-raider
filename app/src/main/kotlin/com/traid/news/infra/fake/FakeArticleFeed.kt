package com.traid.news.infra.fake

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.FeedResult
import com.traid.news.command.application.RawArticle
import com.traid.news.command.domain.ArticleKind
import com.traid.news.command.domain.CollectionTarget
import com.traid.news.command.domain.ExternalKey
import com.traid.news.command.domain.Language
import com.traid.news.command.domain.SourceType
import com.traid.news.command.domain.TargetPriority
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

/** fake 프로필용. 화면에 보일 고정 기사 몇 건을 낸다. 키가 고정이라 다시 돌려도 중복으로 걸러진다. */
@Component
@Profile("fake")
class FakeArticleFeed : ArticleFeed {
    override val sourceType = SourceType.NAVER_NEWS
    override val enabled = true

    override fun fetch(
        from: Instant,
        to: Instant,
        targets: List<CollectionTarget>,
    ): FeedResult =
        FeedResult(
            ARTICLES.map { it.toRaw(to.minus(it.age)) },
            emptyList(),
        )

    private class Sample(
        val key: String,
        val title: String,
        val summary: String,
        val symbol: String,
        val market: Market,
        val language: Language,
        val priority: TargetPriority,
        val age: Duration,
    ) {
        fun toRaw(publishedAt: Instant) =
            RawArticle(
                sourceType = SourceType.NAVER_NEWS,
                externalKey = ExternalKey("https://fake.example/news/$key"),
                kind = ArticleKind.NEWS,
                title = title,
                summary = summary,
                url = "https://fake.example/news/$key",
                publisher = "fake.example",
                publishedAt = publishedAt,
                symbols = setOf(Symbol(symbol)),
                market = market,
                language = language,
                targetPriority = priority,
            )
    }

    private companion object {
        val ARTICLES =
            listOf(
                Sample(
                    "samsung-hbm",
                    "삼성전자, HBM4 양산 일정 앞당긴다",
                    "삼성전자가 차세대 고대역폭 메모리 양산 시점을 당기기로 했다는 소식.",
                    "005930",
                    Market.KR,
                    Language.KO,
                    TargetPriority.HOLDING,
                    Duration.ofMinutes(20),
                ),
                Sample(
                    "hynix-capex",
                    "SK하이닉스 설비투자 확대 전망, 업황 둔화 우려도",
                    "증권가는 설비투자 확대가 단기 수익성에 부담이 될 수 있다고 본다.",
                    "000660",
                    Market.KR,
                    Language.KO,
                    TargetPriority.WATCHLIST,
                    Duration.ofMinutes(75),
                ),
                Sample(
                    "nvda-demand",
                    "Nvidia says data center demand remains strong",
                    "Company commentary points to continued demand for AI accelerators.",
                    "NVDA",
                    Market.US,
                    Language.EN,
                    TargetPriority.HOLDING,
                    Duration.ofMinutes(130),
                ),
                Sample(
                    "tsla-recall",
                    "Tesla recalls vehicles over software issue",
                    "A voluntary recall covers vehicles affected by a software fault.",
                    "TSLA",
                    Market.US,
                    Language.EN,
                    TargetPriority.WATCHLIST,
                    Duration.ofMinutes(240),
                ),
            )
    }
}
