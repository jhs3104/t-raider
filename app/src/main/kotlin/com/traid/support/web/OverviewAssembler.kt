package com.traid.support.web

import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.insight.query.InsightQuery
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.judgment.query.VerdictView
import com.traid.market.query.IndexQuoteView
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.SourceTypeView
import com.traid.support.config.TraidProperties
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 여러 컨텍스트의 query를 모아 화면용 모양으로 조립한다. 어느 컨텍스트에도 속하지 않아 support에 둔다. */
@Component
class OverviewAssembler(
    private val market: MarketQuery,
    private val articles: ArticleQuery,
    private val judgments: JudgmentQuery,
    private val account: AccountQuery,
    private val insight: InsightQuery,
    private val props: TraidProperties,
    private val clock: Clock,
) {
    fun overview(): OverviewDto {
        val now = clock.instant()
        val board = market.indexBoard()
        return OverviewDto(
            asOf = now,
            indices = board.map { it.toDto() },
            usImpact = usImpact(board),
            news =
                newsItems(
                    articles.recent(
                        com.traid.news.query
                            .ArticleFilter(),
                        0,
                        OVERVIEW_NEWS,
                    ),
                ),
            themes = insight.themeBoard(now).take(OVERVIEW_THEMES).map { it.toDto() },
            briefings = briefings(),
            sources = sources(),
        )
    }

    fun briefings(): List<BriefingDto> =
        insight.briefings().map {
            BriefingDto(
                it.category,
                it.categoryLabel,
                it.summary,
                it.krImpact,
                it.usImpact,
                it.sourceArticleIds.map(Any::toString),
                it.generatedAt,
                it.modelId,
            )
        }

    fun themes(): List<ThemeRowDto> = insight.themeBoard(clock.instant()).map { it.toDto() }

    fun newsItems(list: List<ArticleView>): List<NewsItemDto> {
        if (list.isEmpty()) return emptyList()
        val byArticle = judgments.forArticles(list.map { it.id })
        val owned = account.ownedSymbols()
        val names = symbolNames()
        val primary = judgments.primaryModelId()
        return list.map { a ->
            val all = byArticle[a.id].orEmpty()
            val firstSymbol = a.symbols.firstOrNull()
            val reason = articleReason(all)
            val primaryView = pick(all.filter { it.modelId == primary }, firstSymbol)
            val others =
                all
                    .filter { it.modelId != primary }
                    .groupBy { it.modelId }
                    .mapNotNull { (_, v) -> pick(v, firstSymbol) }
            NewsItemDto(
                articleId = a.id.toString(),
                title = a.title,
                url = a.url,
                publisher = a.publisher,
                sourceType = a.sourceType.name,
                publishedAt = a.publishedAt,
                symbols = a.symbols.map { NewsSymbolDto(it.value, names[it] ?: it.value) },
                owned = a.symbols.any { it in owned },
                judgment = primaryView?.toDto(reason),
                otherJudgments = others.map { it.toDto(it.reason) },
            )
        }
    }

    fun sources(): List<SourceStatusDto> {
        val cursors = articles.collectionCursors().associate { it.source to it.lastCollectedUntil }
        val fixed =
            listOf(
                SourceStatusDto("토스증권", props.toss.enabled, null, null),
                SourceStatusDto("네이버 뉴스", props.naver.enabled, cursors[SourceTypeView.NAVER_NEWS], null),
                SourceStatusDto("DART", props.dart.enabled, cursors[SourceTypeView.DART], null),
                SourceStatusDto("SEC EDGAR", props.sec.enabled, cursors[SourceTypeView.EDGAR], null),
                SourceStatusDto("FRED", props.fred.enabled, null, null),
                SourceStatusDto("한국투자증권", props.kis.enabled, null, null),
                SourceStatusDto("Ollama", props.ollama.enabled, null, null),
            )
        return fixed + judgments.modelUsage().map { SourceStatusDto(it.modelId, it.enabled, null, null) }
    }

    /** "어젯밤"이라고 쓰지 않고 관측 날짜를 적는다. 주말·휴장 다음 날에도 어느 날 종가인지 분명하다. */
    private fun usImpact(board: List<IndexQuoteView>): UsImpactDto {
        val nasdaq = board.firstOrNull { it.id == "NASDAQ_COMPOSITE" }
        val night = board.firstOrNull { it.id == "KOSPI200_NIGHT_FUTURES" }
        val closeDate =
            nasdaq
                ?.asOf
                ?.takeIf { nasdaq.configured && nasdaq.changeRate != null }
                ?.let { " (${US_DATE.format(it.atZone(Market.US.zone()))} 종가)" }
                .orEmpty()
        val text = "나스닥 ${describe(nasdaq)}$closeDate, 야간선물 ${describe(night)}"
        return UsImpactDto(nasdaq?.changeRate, night?.changeRate, text)
    }

    private fun describe(q: IndexQuoteView?): String =
        when {
            q == null || !q.configured -> "출처 미설정"
            q.changeRate == null -> "데이터 없음"
            else -> percent(q.changeRate!!)
        }

    private fun symbolNames(): Map<Symbol, String> {
        val names = linkedMapOf<Symbol, String>()
        account.universe().forEach { names[it.symbol] = it.name }
        account.watchlist().forEach { names[it.symbol] = it.name }
        account.holdings().forEach { names[it.symbol] = it.name }
        return names
    }

    /** 기사 대상 종목의 판정을 먼저, 없으면 시장 전체 판정, 그것도 없으면 아무거나. 같은 조건이면 가장 늦은 것. */
    private fun pick(
        candidates: List<JudgmentView>,
        firstSymbol: Symbol?,
    ): JudgmentView? {
        val latest = compareBy<JudgmentView> { it.judgedAt }
        return candidates.filter { it.targetSymbol == firstSymbol && firstSymbol != null }.maxWithOrNull(latest)
            ?: candidates.filter { it.targetSymbol == null }.maxWithOrNull(latest)
            ?: candidates.maxWithOrNull(latest)
    }

    /** 이유는 설명을 쓰는 모델(Ollama, fake-llm)의 것을 먼저 쓴다. */
    private fun articleReason(all: List<JudgmentView>): String? =
        all
            .sortedBy { if (it.modelId.startsWith("ollama:") || it.modelId == "fake-llm") 0 else 1 }
            .firstNotNullOfOrNull { it.reason }

    private fun JudgmentView.toDto(reason: String?) =
        JudgmentDto(
            modelId = modelId,
            verdict = verdict.name,
            label = if (withheld) WITHHELD_LABEL else verdict.label(),
            probability = probability,
            withheld = withheld,
            reason = reason,
            late = late,
        )

    private fun VerdictView.label() = label

    private fun IndexQuoteView.toDto() =
        IndexDto(id, label, value, change, changeRate, status?.name, status?.label, source, configured, asOf)

    private fun com.traid.insight.query.ThemeRow.toDto() =
        ThemeRowDto(themeId, name, articles7d, growth, positiveRatio, symbols.map { it.value })

    companion object {
        const val WITHHELD_LABEL = "판단 보류"
        private const val OVERVIEW_NEWS = 10
        private const val OVERVIEW_THEMES = 5
        private val US_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN)

        /** 부호를 붙인 소수 두 자리 퍼센트. 0.0112 -> "+1.12%". */
        fun percent(rate: BigDecimal): String {
            val pct = rate.multiply(BigDecimal(100)).setScale(2, RoundingMode.HALF_UP)
            val sign = if (pct.signum() > 0) "+" else ""
            return "$sign${pct.toPlainString()}%"
        }
    }
}
