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
            val marks = judgmentsFor(sym, page.candles.firstOrNull()?.time)
            CandlesDto(
                page.candles,
                marks.judgments,
                runCatching { assembler.nameOf(sym) }.getOrNull(),
                page.nextBefore,
                runCatching { listed.exchangeOf(sym, Market.inferFrom(symbol)) }.getOrNull()?.name,
                runCatching { chartLevelsOf(page.candles, interval) }.getOrNull(),
                // 주 판정자를 알 수 없어도 차트는 내보낸다(화면은 목록의 첫 모델로 그린다).
                runCatching { judgments.primaryModelId() }.getOrNull(),
                marks.from,
            )
        }
    }

    /** judgments는 그 종목 기사의 판정(모든 모델). from이 있으면 기사 상한에 걸려 그 시각 이후 것만 빠짐없이 들어 있다는 뜻이다. */
    private class JudgmentMarks(
        val judgments: List<CandleJudgmentDto>,
        val from: Instant?,
    )

    /** 첫 봉의 시각 이후에 발행된 그 종목 기사(최신부터 [ARTICLE_LIMIT]건까지)의 판정. 봉이 없으면 판정도 없다. */
    private fun judgmentsFor(
        sym: Symbol,
        firstBarAt: Instant?,
    ): JudgmentMarks {
        if (firstBarAt == null) return JudgmentMarks(emptyList(), null)
        val recent = articles.recent(ArticleFilter(symbols = setOf(sym), publishedFrom = firstBarAt), 0, ARTICLE_LIMIT)
        // 상한에 걸리면 그보다 오래된 기사가 잘렸을 수 있으므로, 빠짐없이 담긴 범위는 포함된 가장 오래된 기사부터다.
        // 걸리지 않았으면 이 응답의 봉 범위 안 판정이 전부 들어 있고, 그때는 null이다(화면은 안내를 띄우지 않는다).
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
