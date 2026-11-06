package com.traid.support.web

import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class InstrumentController(
    private val market: MarketQuery,
    private val articles: ArticleQuery,
    private val judgments: JudgmentQuery,
) {
    @GetMapping("/api/instruments/{symbol}/candles")
    fun candles(
        @PathVariable symbol: String,
        @RequestParam(defaultValue = "1d") interval: String,
        @RequestParam(defaultValue = "120") count: Int,
    ): CandlesDto {
        if (interval != "1m" && interval != "1d") throw BadRequestException("interval은 1m 또는 1d만 쓸 수 있습니다")
        if (count < 1) throw BadRequestException("count는 1 이상이어야 합니다")
        // 모르는 종목이나 형식이 틀린 코드는 오류가 아니라 빈 차트다.
        val sym = runCatching { Symbol(symbol) }.getOrNull() ?: return CandlesDto(emptyList(), emptyList())
        val candles =
            try {
                market.instrumentCandles(sym, interval, count.coerceAtMost(MAX_COUNT))
            } catch (_: Exception) {
                emptyList()
            }
        return CandlesDto(
            candles.map { CandleDto(it.time, it.open, it.high, it.low, it.close, it.volume) },
            judgmentsFor(sym),
        )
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
                    if (it.withheld) OverviewAssembler.WITHHELD_LABEL else it.verdict.label,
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
