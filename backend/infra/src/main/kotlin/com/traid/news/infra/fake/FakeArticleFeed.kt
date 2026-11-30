package com.traid.news.infra.fake

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.news.command.application.ArticleFeed
import com.traid.news.command.application.FeedResult
import com.traid.news.command.application.RawArticle
import com.traid.news.command.domain.vo.ArticleKind
import com.traid.news.command.domain.vo.CollectionTarget
import com.traid.news.command.domain.vo.ExternalKey
import com.traid.news.command.domain.vo.Language
import com.traid.news.command.domain.vo.SourceType
import com.traid.news.command.domain.vo.TargetPriority
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant

/** fake 프로필용. 화면에 보일 고정 기사 몇 건을 낸다. 키가 고정이라 다시 돌려도 중복으로 걸러진다. */
@Component
@Profile("fake")
class FakeArticleFeed : ArticleFeed {
    override val sourceType = SourceType.YONHAP_RSS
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
        val symbol: String?,
        val market: Market,
        val language: Language,
        val priority: TargetPriority,
        val age: Duration,
    ) {
        fun toRaw(publishedAt: Instant) =
            RawArticle(
                sourceType = SourceType.YONHAP_RSS,
                externalKey = ExternalKey("https://fake.example/news/$key"),
                kind = ArticleKind.NEWS,
                title = title,
                summary = summary,
                url = "https://fake.example/news/$key",
                publisher = "fake.example",
                publishedAt = publishedAt,
                symbols = symbol?.let { setOf(Symbol(it)) }.orEmpty(),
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
                Sample(
                    "fed-rate",
                    "미 연준 금리 동결 시사",
                    "연준 인사들이 당분간 기준금리를 유지할 수 있다고 밝혔다.",
                    null,
                    Market.US,
                    Language.KO,
                    TargetPriority.MARKET_KEYWORD,
                    Duration.ofMinutes(45),
                ),
                Sample(
                    "oil-surge",
                    "국제 유가 급등, 중동 공급 불안 겹쳐",
                    "중동 지역 긴장으로 국제 유가가 크게 올랐다.",
                    null,
                    Market.KR,
                    Language.KO,
                    TargetPriority.MARKET_KEYWORD,
                    Duration.ofMinutes(100),
                ),
                Sample(
                    "us-tariff",
                    "미국 관세 인상 발표, 수출 업종 긴장",
                    "미국이 일부 수입품 관세를 올린다고 발표했다.",
                    null,
                    Market.KR,
                    Language.KO,
                    TargetPriority.MARKET_KEYWORD,
                    Duration.ofMinutes(160),
                ),
                Sample(
                    "bok-rate",
                    "한국은행 금리 결정 앞두고 시장 관망",
                    "한국은행 금통위를 앞두고 투자자들이 관망세를 보이고 있다.",
                    null,
                    Market.KR,
                    Language.KO,
                    TargetPriority.MARKET_KEYWORD,
                    Duration.ofMinutes(200),
                ),
            )
    }
}
