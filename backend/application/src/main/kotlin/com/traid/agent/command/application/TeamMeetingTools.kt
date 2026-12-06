package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.vo.DisclosureAssessment
import com.traid.agent.command.domain.vo.MoodState
import com.traid.agent.command.domain.vo.TeamTool
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.market.query.MarketQuery
import com.traid.news.query.ArticleFilter
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.trading.query.PaperBookView
import com.traid.trading.query.TradingQuery
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/**
 * 도구 한 번의 결과. [data]는 역할의 입력에 들어간다. 기록에는 [resultIds]와, 나중에 바뀌는 값을 주는 도구면 [snapshot](= [data])이 남는다.
 * [headlineTexts]는 [TeamTool.HEADLINES]가 준 기사 제목·요약이고 글 검사(원문 옮기기)에만 쓴다.
 */
data class ToolResult(
    val tool: TeamTool,
    val input: Map<String, Any?>,
    val data: Any?,
    val resultIds: List<String>,
    val failed: Boolean,
    val headlineTexts: List<String> = emptyList(),
) {
    val snapshot: Any? get() = if (!failed && tool in TeamMeetingTools.SNAPSHOT_TOOLS) data else null
}

/**
 * 회의 도구(ADR-0037 5절). 읽기만 하고, 다른 컨텍스트는 query 인터페이스로만 읽는다.
 * 기사 원문은 [TeamTool.HEADLINES]만 싣고, 그 도구는 뉴스 역할만 부를 수 있다([TeamTool.allowed]).
 */
class TeamMeetingTools(
    private val market: MarketQuery,
    private val clusters: EventClusterQuery,
    private val judgments: JudgmentQuery,
    private val articles: ArticleQuery,
    private val trading: TradingQuery,
    private val messages: AgentMessageRepository,
) {
    fun run(
        tool: TeamTool,
        m: Market,
        sessionDate: LocalDate,
        symbols: List<Symbol>,
        now: Instant,
    ): ToolResult {
        val input = mapOf("market" to m.name, "sessionDate" to sessionDate, "symbols" to symbols.map { it.value }, "asOf" to now)
        return try {
            val (data, ids) =
                when (tool) {
                    TeamTool.CHART_LEVELS -> chart(m, symbols, now)
                    TeamTool.DISCLOSURES -> disclosures(m, symbols, now)
                    TeamTool.PRIMARY_JUDGMENTS -> primaryJudgments(m, symbols, now)
                    TeamTool.HEADLINES -> headlines(m, symbols, now)
                    TeamTool.MARKET_MOOD -> mood(m, sessionDate, now)
                    TeamTool.TEAM_BOOK -> teamBook(m)
                }
            val texts = if (tool == TeamTool.HEADLINES) headlineTexts(data) else emptyList()
            ToolResult(tool, input, data, ids.take(MAX_IDS), false, texts)
        } catch (e: Exception) {
            ToolResult(tool, input, null, emptyList(), true)
        }
    }

    private fun chart(
        m: Market,
        symbols: List<Symbol>,
        now: Instant,
    ): Pair<Any?, List<String>> {
        val today = MarketSessions.tradingDateOf(m, now)
        val out = linkedMapOf<String, Any?>()
        val ids = mutableListOf<String>()
        for (s in symbols) {
            val facts =
                runCatching {
                    ChartFactsCalculator.compute(
                        m,
                        market.dailyBars(s, m, today.minusDays(OpinionSnapshotBuilder.CHART_CALENDAR_DAYS), today),
                        now,
                    )
                }.getOrNull()
            out[s.value] = facts?.toMap()
            if (facts != null) ids += "${s.value}@${facts.asOfBar}"
        }
        return out to ids
    }

    /** 공시는 종류와 공시 판정만 싣고 제목은 싣지 않는다. */
    private fun disclosures(
        m: Market,
        symbols: List<Symbol>,
        now: Instant,
    ): Pair<Any?, List<String>> {
        val since = now.minus(LOOKBACK)
        val bySymbol =
            symbols.associateWith { s ->
                clusters.recentForSymbol(s, m, since, PER_SYMBOL).filter { it.kind == ClusterKindView.DISCLOSURE }
            }
        val firsts = bySymbol.values.flatten().map { it.firstArticleId }
        val assessed = if (firsts.isEmpty()) emptyList() else messages.disclosuresFor(firsts)
        val ids = mutableListOf<String>()
        val out =
            bySymbol.entries.associate { (s, list) ->
                s.value to
                    list.map { c ->
                        ids += c.id.toString()
                        val a = assessed.filter { it.subjectArticleId == c.firstArticleId && it.symbol == s }.maxByOrNull { it.createdAt }
                        a?.let { ids += it.id.toString() }
                        val facts = a?.let { msg -> DISCLOSURE_FACTS(msg) }
                        mapOf("clusterId" to c.id, "publishedAt" to c.firstPublishedAt, "assessment" to facts)
                    }
            }
        return out to ids
    }

    /** 주 판정자의 판정. 판단 보류·늦음·소급은 뺀다. */
    private fun primaryJudgments(
        m: Market,
        symbols: List<Symbol>,
        now: Instant,
    ): Pair<Any?, List<String>> {
        val primary = judgments.primaryModelId()
        val list =
            judgments
                .primaryStockJudgmentsSince(now.minus(LOOKBACK), now)
                .filter {
                    it.modelId == primary && it.targetMarket == m && it.targetSymbol in symbols && !it.withheld && !it.late && !it.backfill
                }.sortedByDescending { it.publishedAt }
                .take(MAX_ITEMS)
        val out =
            list.groupBy { it.targetSymbol!!.value }.mapValues { (_, js) ->
                js.map {
                    mapOf(
                        "judgmentId" to it.id,
                        "articleId" to it.articleId,
                        "verdict" to it.verdict.name,
                        "probability" to it.probability,
                        "publishedAt" to it.publishedAt,
                    )
                }
            }
        return out to list.map { it.id.toString() }
    }

    /** 기사 원문(제목·요약). 뉴스 역할만 받는다. */
    private fun headlines(
        m: Market,
        symbols: List<Symbol>,
        now: Instant,
    ): Pair<Any?, List<String>> {
        val list =
            articles
                .recent(ArticleFilter(market = m, symbols = symbols.toSet(), publishedFrom = now.minus(LOOKBACK)), 0, HEADLINE_PAGE)
                .filter { !it.backfill }
                .sortedByDescending { it.publishedAt }
                .take(MAX_ITEMS)
        val out =
            list.map {
                mapOf(
                    "articleId" to it.id,
                    "symbols" to it.symbols.map { s -> s.value }.sorted(),
                    "title" to it.title.take(TITLE_MAX),
                    "summary" to it.summary.take(SUMMARY_MAX),
                    "publishedAt" to it.publishedAt,
                )
            }
        return out to list.map { it.id.toString() }
    }

    /**
     * 분위기는 이 회의의 매매일 것만 싣는다(국내 장전 회의가 전날 분위기를 받지 않게). 없으면 비운다.
     * 판단 보류나 늦은 분위기는 방향과 확률을 빼고 그 표시만 싣는다.
     */
    private fun mood(
        m: Market,
        sessionDate: LocalDate,
        now: Instant,
    ): Pair<Any?, List<String>> {
        val ids = mutableListOf<String>()
        val msg = runCatching { messages.latestMood(m, now) }.getOrNull()?.takeIf { it.sessionDate == sessionDate }
        val mood =
            msg?.let {
                ids += it.id.toString()
                if (it.withheld || it.late) {
                    mapOf("withheld" to it.withheld, "late" to it.late, "sessionDate" to it.sessionDate)
                } else {
                    mapOf(
                        "state" to (MoodState.fromWire(it.label)?.wire ?: it.label),
                        "probability" to it.probability,
                        "withheld" to false,
                        "late" to false,
                        "sessionDate" to it.sessionDate,
                    )
                }
            }
        val indexIds = if (m == Market.KR) KR_INDEXES else US_INDEXES
        val indexes =
            market.indexBoard().filter { it.id in indexIds && it.value != null }.map {
                ids += "${it.id}@${it.asOf}"
                mapOf("id" to it.id, "value" to it.value, "changeRate" to it.changeRate, "asOf" to it.asOf)
            }
        val globals =
            market.globalIndicators().filter { it.value != null }.take(MAX_ITEMS).map {
                ids += "${it.id}@${it.asOf}"
                mapOf("id" to it.id, "group" to it.group, "value" to it.value, "changeRate" to it.changeRate, "asOf" to it.asOf)
            }
        return mapOf("mood" to mood, "indexes" to indexes, "globalIndicators" to globals) to ids
    }

    /** TEAM 장부만 읽는다(ADR-0037 5절). */
    private fun teamBook(m: Market): Pair<Any?, List<String>> {
        val positions = trading.positions(PaperBookView.TEAM).filter { it.market == m }
        val limits = trading.limitsToday(PaperBookView.TEAM)
        val data =
            mapOf(
                "positions" to
                    positions.map {
                        mapOf(
                            "symbol" to it.symbol,
                            "quantity" to it.quantity,
                            "avgCost" to it.avgCost,
                            "lastPrice" to it.lastPrice,
                            "returnPct" to it.returnPct,
                            "openedAt" to it.openedAt,
                            "stopPrice" to it.stopPrice,
                        )
                    },
                "limits" to
                    mapOf(
                        "date" to limits.date,
                        "ordersToday" to limits.ordersToday,
                        "maxOrdersPerDay" to limits.maxOrdersPerDay,
                        "realizedPnlKrw" to limits.realizedPnlKrw,
                        "dailyLossKrw" to limits.dailyLossKrw,
                        "holdings" to limits.holdings,
                        "maxHoldings" to limits.maxHoldings,
                        "perSymbolMaxKrw" to limits.perSymbolMaxKrw,
                        "buysHalted" to limits.buysHalted,
                    ),
            )
        return data to (positions.map { "TEAM:${it.symbol}" } + "TEAM-limits@${limits.date}")
    }

    private fun headlineTexts(data: Any?): List<String> =
        (data as? List<*>).orEmpty().flatMap { row ->
            val r = row as? Map<*, *> ?: return@flatMap emptyList()
            listOfNotNull(r["title"] as? String, r["summary"] as? String)
        }

    companion object {
        /** 결과를 그대로 기록에 남기는 도구: 값이 나중에 바뀌어 ID로는 역할이 본 것을 되살릴 수 없다. */
        val SNAPSHOT_TOOLS: Set<TeamTool> = setOf(TeamTool.TEAM_BOOK, TeamTool.MARKET_MOOD, TeamTool.CHART_LEVELS)

        val LOOKBACK: Duration = Duration.ofDays(3)
        private const val PER_SYMBOL = 5
        private const val MAX_ITEMS = 20
        private const val MAX_IDS = 200
        private const val TITLE_MAX = 200
        private const val SUMMARY_MAX = 300
        private val KR_INDEXES = setOf("KOSPI", "KOSPI200", "KOSDAQ")
        private val US_INDEXES = setOf("SP500", "NASDAQ_COMPOSITE")

        private const val HEADLINE_PAGE = 50

        private val DISCLOSURE_FACTS: (AgentMessage) -> Map<String, Any?>? = { msg ->
            val d = DisclosureAssessment.fromPayload(msg.payload)
            d?.let {
                if (msg.withheld) {
                    mapOf("withheld" to true, "category" to it.category.wire, "materiality" to it.materiality.wire)
                } else {
                    mapOf(
                        "impact" to it.impact.wire,
                        "probability" to msg.probability,
                        "category" to it.category.wire,
                        "materiality" to it.materiality.wire,
                    )
                }
            }
        }
    }
}
