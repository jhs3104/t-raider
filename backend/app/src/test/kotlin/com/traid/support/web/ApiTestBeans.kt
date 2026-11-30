package com.traid.support.web

import com.traid.account.command.application.WatchlistUseCase
import com.traid.account.query.AccountQuery
import com.traid.evaluation.query.AccuracyQuery
import com.traid.insight.command.application.ApproveThemeCandidateUseCase
import com.traid.insight.query.InsightQuery
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.market.query.StockNameLookup
import com.traid.news.query.ArticleQuery
import com.traid.support.config.TraidProperties
import com.traid.support.toss.InMemoryTossCredentialStore
import com.traid.support.toss.TossCredentialCipher
import com.traid.support.toss.TossCredentialProvider
import io.mockk.mockk
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** 컨트롤러 테스트용 가짜 빈. 쿼리 인터페이스는 MockK로 만들고 테스트마다 every로 채운다. */
@TestConfiguration
@EnableConfigurationProperties(TraidProperties::class)
class ApiTestBeans {
    @Bean fun marketQuery(): MarketQuery = mockk()

    @Bean fun heatmapQuery(): com.traid.market.query.HeatmapQuery = mockk()

    @Bean fun articleQuery(): ArticleQuery = mockk()

    @Bean fun judgmentQuery(): JudgmentQuery = mockk()

    @Bean fun accountQuery(): AccountQuery = mockk()

    @Bean fun insightQuery(): InsightQuery = mockk()

    @Bean fun accuracyQuery(): AccuracyQuery = mockk()

    @Bean fun listedStockQuery(): ListedStockQuery = mockk()

    @Bean fun stockNameLookup(): StubNameLookup = StubNameLookup()

    @Bean fun watchlistService(): WatchlistUseCase = mockk()

    @Bean fun chartDrawingService(): com.traid.account.command.application.ChartDrawingUseCase = mockk()

    @Bean fun chartDrawingQuery(): com.traid.account.query.ChartDrawingQuery = mockk()

    @Bean fun chartAccuracyQuery(): com.traid.evaluation.query.ChartAccuracyQuery = mockk(relaxed = true)

    @Bean fun chartJudgmentQuery(): com.traid.judgment.query.ChartJudgmentQuery = mockk()

    @Bean fun judgeChartService(): com.traid.judgment.command.application.JudgeChartUseCase = mockk()

    @Bean fun approveService(): ApproveThemeCandidateUseCase = mockk()

    @Bean fun tossCredentialProvider(
        props: TraidProperties,
        clock: Clock,
    ) = TossCredentialProvider(
        props.toss,
        InMemoryTossCredentialStore(),
        TossCredentialCipher(Path.of("build/test-unused.key")),
        clock,
    )

    @Bean fun clock(): Clock = Clock.fixed(Instant.parse("2026-11-07T00:00:00Z"), ZoneOffset.UTC)
}

/** 토스 이름 조회 대신 쓰는 가짜. names에 넣은 종목만 찾는다. */
class StubNameLookup : StockNameLookup {
    var names: Map<com.traid.common.Symbol, String> = emptyMap()

    override fun lookup(symbols: Collection<com.traid.common.Symbol>) = names.filterKeys { it in symbols }
}
