package com.traid.support.web

import com.traid.account.command.application.WatchlistService
import com.traid.account.query.AccountQuery
import com.traid.evaluation.query.AccuracyQuery
import com.traid.insight.command.application.ApproveThemeCandidateService
import com.traid.insight.query.InsightQuery
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleQuery
import com.traid.support.config.TraidProperties
import io.mockk.mockk
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

/** 컨트롤러 테스트용 가짜 빈. 쿼리 인터페이스는 MockK로 만들고 테스트마다 every로 채운다. */
@TestConfiguration
@EnableConfigurationProperties(TraidProperties::class)
class ApiTestBeans {
    @Bean fun marketQuery(): MarketQuery = mockk()

    @Bean fun articleQuery(): ArticleQuery = mockk()

    @Bean fun judgmentQuery(): JudgmentQuery = mockk()

    @Bean fun accountQuery(): AccountQuery = mockk()

    @Bean fun insightQuery(): InsightQuery = mockk()

    @Bean fun accuracyQuery(): AccuracyQuery = mockk()

    @Bean fun listedStockQuery(): ListedStockQuery = mockk()

    @Bean fun watchlistService(): WatchlistService = mockk()

    @Bean fun approveService(): ApproveThemeCandidateService = mockk()

    @Bean fun clock(): Clock = Clock.fixed(Instant.parse("2026-11-07T00:00:00Z"), ZoneOffset.UTC)
}
