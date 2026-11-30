package com.traid.support.web.assembler

import com.traid.account.query.AccountQuery
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.insight.query.InsightQuery
import com.traid.insight.query.ThemeRow
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.JudgmentView
import com.traid.market.query.IndexQuoteView
import com.traid.market.query.ListedStockQuery
import com.traid.market.query.MarketQuery
import com.traid.market.query.StockNameLookup
import com.traid.market.query.namesWithAccount
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ArticleView
import com.traid.news.query.SourceTypeView
import com.traid.support.config.TraidProperties
import com.traid.support.web.dto.ArticleSourceDto
import com.traid.support.web.dto.BriefingDto
import com.traid.support.web.dto.IndexDto
import com.traid.support.web.dto.JudgmentDto
import com.traid.support.web.dto.NewsItemDto
import com.traid.support.web.dto.NewsSymbolDto
import com.traid.support.web.dto.OverviewDto
import com.traid.support.web.dto.SourceStatusDto
import com.traid.support.web.dto.ThemeRowDto
import com.traid.support.web.dto.UsImpactDto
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
    private val listed: ListedStockQuery,
    private val nameLookup: StockNameLookup,
    private val insight: InsightQuery,
    private val props: TraidProperties,
    private val tossCredentials: com.traid.support.toss.TossCredentialProvider,
    private val clock: Clock,
) {
    fun overview(): OverviewDto {
        val now = clock.instant()
        val board = market.indexBoard()
        return OverviewDto(
            asOf = now,
            indices = board.map { it.toDto() },
            usImpact = usImpact(board),
            news = newsItems(articles.recent(ArticleFilter(), 0, OVERVIEW_NEWS)),
            themes =
                insight.themeBoard(now).take(OVERVIEW_THEMES).let { rows ->
                    val names = themeNames(rows)
                    rows.map { it.toDto(names) }
                },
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

    fun themes(): List<ThemeRowDto> {
        val rows = insight.themeBoard(clock.instant())
        val names = themeNames(rows)
        return rows.map { it.toDto(names) }
    }

    private fun themeNames(rows: List<ThemeRow>): Map<Symbol, String> {
        val symbols = rows.flatMap { it.symbols }
        return if (symbols.isEmpty()) emptyMap() else withExternalNames(instrumentNames(), symbols)
    }

    /** 계좌와 종목 마스터에 없는 종목은 외부(토스)에서 이름을 찾아 채운다. 못 찾으면 그대로 두어 화면이 코드를 쓴다. */
    private fun withExternalNames(
        names: Map<Symbol, String>,
        symbols: Collection<Symbol>,
    ): Map<Symbol, String> {
        val missing = symbols.filter { it !in names }.distinct()
        return if (missing.isEmpty()) names else names + nameLookup.lookup(missing)
    }

    /** 종목 여럿의 이름. 계좌, 종목 마스터, 토스 순. 못 찾은 종목은 빠진다. */
    fun namesOf(symbols: Collection<Symbol>): Map<Symbol, String> =
        if (symbols.isEmpty()) emptyMap() else withExternalNames(instrumentNames(), symbols)

    /** 한 종목의 이름. 계좌, 종목 마스터, 토스 순. 없으면 null. */
    fun nameOf(symbol: Symbol): String? = withExternalNames(instrumentNames(), listOf(symbol))[symbol]

    /** 요청 하나에서 기사 묶음을 여러 번 만들 때 한 번만 읽어 재사용하는 계좌·판정자 조회 결과. */
    data class NewsLookups(
        val owned: Set<Symbol>,
        val names: Map<Symbol, String>,
        val primary: String,
    )

    fun newsLookups() = NewsLookups(account.ownedSymbols(), instrumentNames(), judgments.primaryModelId())

    /** 이름 규칙: 계좌 이름, 상장 종목 이름, 코드 순. 요청마다 한 번만 만든다. */
    fun instrumentNames(): Map<Symbol, String> = listed.namesWithAccount(account.instrumentNames())

    fun newsItems(
        list: List<ArticleView>,
        lookups: NewsLookups? = null,
    ): List<NewsItemDto> {
        if (list.isEmpty()) return emptyList()
        val byArticle = judgments.forArticles(list.map { it.id })
        val otherSources = articles.otherSources(list.map { it.id })
        val (owned, baseNames, primary) = lookups ?: newsLookups()
        val names = withExternalNames(baseNames, list.flatMap { it.symbols })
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
                sources =
                    listOf(ArticleSourceDto(a.sourceType.name, a.publisher, a.url)) +
                        otherSources[a.id].orEmpty().map { ArticleSourceDto(it.sourceType.name, null, it.url) },
            )
        }
    }

    fun sources(): List<SourceStatusDto> {
        val cursors = articles.collectionCursors().associate { it.source to it.lastCollectedUntil }
        val fixed =
            listOf(
                Triple("토스증권", tossCredentials.enabled, null),
                Triple("한국투자증권 뉴스", props.kis.enabled, SourceTypeView.KIS_NEWS_KR),
                Triple("연합뉴스", props.yonhap.enabled, SourceTypeView.YONHAP_RSS),
                Triple("DART", props.dart.enabled, SourceTypeView.DART),
                Triple("SEC EDGAR", props.sec.enabled, SourceTypeView.EDGAR),
                Triple("FRED", props.fred.enabled, null),
                Triple("한국투자증권", props.kis.enabled, null),
                Triple("Ollama", props.ollama.enabled, null),
            ).map { (name, enabled, type) -> SourceStatusDto(name, enabled, type?.let { cursors[it] }, null) }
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
            label = displayLabel(),
            probability = probability,
            withheld = withheld,
            reason = reason,
            late = late,
        )

    private fun IndexQuoteView.toDto() =
        IndexDto(id, label, value, change, changeRate, status?.name, status?.label, source, configured, asOf)

    private fun ThemeRow.toDto(names: Map<Symbol, String>) =
        ThemeRowDto(themeId, name, articles7d, growth, positiveRatio, symbols.map { NewsSymbolDto(it.value, names[it] ?: it.value) })

    companion object {
        private const val WITHHELD_LABEL = "판단 보류"
        private const val OVERVIEW_NEWS = 10
        private const val OVERVIEW_THEMES = 5
        private val US_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("M월 d일", Locale.KOREAN)

        /** 화면에 보이는 판정 이름. 기준값 미달이면 판정 대신 "판단 보류". */
        fun JudgmentView.displayLabel(): String = if (withheld) WITHHELD_LABEL else verdict.label

        /** 부호를 붙인 소수 두 자리 퍼센트. 0.0112 -> "+1.12%". */
        fun percent(rate: BigDecimal): String {
            val pct = rate.multiply(BigDecimal(100)).setScale(2, RoundingMode.HALF_UP)
            val sign = if (pct.signum() > 0) "+" else ""
            return "$sign${pct.toPlainString()}%"
        }
    }
}
