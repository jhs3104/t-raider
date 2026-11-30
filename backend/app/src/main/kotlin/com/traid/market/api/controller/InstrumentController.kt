package com.traid.market.api.controller

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.api.dto.CandleJudgmentDto
import com.traid.market.api.dto.CandlesDto
import com.traid.market.query.CandlePageView
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.market.query.chartLevelsOf
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.support.web.assembler.OverviewAssembler
import com.traid.support.web.error.BadRequestException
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
        val sym = runCatching { Symbol(symbol) }.getOrNull() ?: return CandlesDto(emptyList(), emptyList())
        val beforeAt =
            before?.let { runCatching { Instant.parse(it) }.getOrNull() ?: throw BadRequestException("before는 ISO 8601 시각이어야 합니다") }
        val page =
            try {
                market.instrumentCandlePage(sym, interval, count.coerceAtMost(MAX_COUNT), beforeAt)
            } catch (_: Exception) {
                CandlePageView(emptyList(), null)
            }
        return if (beforeAt != null) {
            CandlesDto(page.candles, emptyList(), null, page.nextBefore)
        } else {
            val marks = judgmentsFor(sym, page.candles.firstOrNull()?.time)
            CandlesDto(
                page.candles,
                marks.judgments,
                runCatching { assembler.nameOf(sym) }.getOrNull(),
                page.nextBefore,
                runCatching { listed.exchangeOf(sym, Market.inferFrom(symbol)) }.getOrNull()?.name,
                runCatching { chartLevelsOf(page.candles, interval) }.getOrNull(),
                runCatching { judgments.primaryModelId() }.getOrNull(),
                marks.from,
            )
        }
    }

    private class JudgmentMarks(
        val judgments: List<CandleJudgmentDto>,
        val from: Instant?,
    )

    private fun judgmentsFor(
        sym: Symbol,
        firstBarAt: Instant?,
    ): JudgmentMarks {
        if (firstBarAt == null) return JudgmentMarks(emptyList(), null)
        val recent = articles.recent(ArticleFilter(symbols = setOf(sym), publishedFrom = firstBarAt), 0, ARTICLE_LIMIT)
        val from = if (recent.size >= ARTICLE_LIMIT) recent.minOf { it.publishedAt } else null
        if (recent.isEmpty()) return JudgmentMarks(emptyList(), from)
        val titles = recent.associate { it.id to it.title }
        val marks =
            judgments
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
        return JudgmentMarks(marks, from)
    }

    private companion object {
        const val MAX_COUNT = 200
        const val ARTICLE_LIMIT = 1000
    }
}
