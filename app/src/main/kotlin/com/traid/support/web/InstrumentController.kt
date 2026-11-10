package com.traid.support.web

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.CandlePageView
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.market.query.chartLevelsOf
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

@RestController
class InstrumentController(
    private val market: MarketQuery,
    private val articles: ArticleQuery,
    private val judgments: JudgmentQuery,
    private val assembler: OverviewAssembler,
    private val listed: ListedStockQuery,
) {
    @GetMapping("/api/instruments/{symbol}/candles")
    fun candles(
        @PathVariable symbol: String,
        @RequestParam(defaultValue = "1d") interval: String,
        @RequestParam(defaultValue = "120") count: Int,
        @RequestParam(required = false) before: String?,
    ): CandlesDto {
        if (interval != "1m" && interval != "1d") throw BadRequestException("interval은 1m 또는 1d만 쓸 수 있습니다")
        if (count < 1) throw BadRequestException("count는 1 이상이어야 합니다")
        // 모르는 종목이나 형식이 틀린 코드는 오류가 아니라 빈 차트다.
        val sym = runCatching { Symbol(symbol) }.getOrNull() ?: return CandlesDto(emptyList(), emptyList())
        val beforeAt =
            before?.let { runCatching { Instant.parse(it) }.getOrNull() ?: throw BadRequestException("before는 ISO 8601 시각이어야 합니다") }
        val page =
            try {
                market.instrumentCandlePage(sym, interval, count.coerceAtMost(MAX_COUNT), beforeAt)
            } catch (_: Exception) {
                CandlePageView(emptyList(), null)
            }
        // 더 이전 봉을 받는 요청에는 이름과 판정을 다시 보내지 않는다.
        return if (beforeAt != null) {
            CandlesDto(page.candles, emptyList(), null, page.nextBefore)
        } else {
            CandlesDto(
                page.candles,
                judgmentsFor(sym),
                runCatching { assembler.nameOf(sym) }.getOrNull(),
                page.nextBefore,
                runCatching { listed.exchangeOf(sym, Market.inferFrom(symbol)) }.getOrNull()?.name,
                runCatching { chartLevelsOf(page.candles, interval) }.getOrNull(),
            )
        }
    }

    private fun judgmentsFor(sym: Symbol): List<CandleJudgmentDto> {
        val recent = articles.recent(ArticleFilter(symbols = setOf(sym)), 0, ARTICLE_LIMIT)
        if (recent.isEmpty()) return emptyList()
        val titles = recent.associate { it.id to it.title }
        return judgments
            .forArticles(recent.map { it.id })
            .values
            .flatten()
            .filter { it.targetSymbol == sym }
            .sortedBy { it.judgedAt }
            .map {
                CandleJudgmentDto(
                    it.articleId.toString(),
                    titles[it.articleId].orEmpty(),
                    it.modelId,
                    it.verdict.name,
                    with(OverviewAssembler) { it.displayLabel() },
                    it.probability,
                    it.withheld,
                    it.late,
                    it.publishedAt,
                    it.judgedAt,
                )
            }
    }

    private companion object {
        const val MAX_COUNT = 200
        const val ARTICLE_LIMIT = 50
    }
}
