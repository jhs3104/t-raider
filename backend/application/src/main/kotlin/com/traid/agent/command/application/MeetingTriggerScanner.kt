package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.MeetingTrigger
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.service.EventMeetingService
import com.traid.agent.command.domain.vo.DisclosureAssessment
import com.traid.agent.command.domain.vo.EventMeetingLimits
import com.traid.agent.command.domain.vo.Materiality
import com.traid.agent.command.domain.vo.MeetingTriggerKind
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.judgment.query.JudgmentQuery
import com.traid.judgment.query.VerdictView
import com.traid.market.query.MarketQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import com.traid.trading.query.PositionView
import java.math.MathContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * 회의 사건을 찾는다(ADR-0038 2절). 다른 컨텍스트는 query 인터페이스로만 읽는다.
 * 모두 [scope](엔진과 같은 대상 종목과 TEAM 보유 종목) 안의 종목만 본다. 가격·지수 사건은 정규장 안에서만 찾는다.
 * 이미 기록한 사건을 거르는 것과 상한은 부르는 쪽([TeamMeetingUseCase], [EventMeetingService])이 맡는다.
 */
class MeetingTriggerScanner(
    private val messages: AgentMessageRepository,
    private val clusters: EventClusterQuery,
    private val judgments: JudgmentQuery,
    private val market: MarketQuery,
    private val limits: EventMeetingLimits,
    private val lookback: Duration,
) {
    fun scan(
        m: Market,
        sessionDate: LocalDate,
        now: Instant,
        inSession: Boolean,
        scope: Set<Symbol>,
        positions: List<PositionView>,
    ): List<MeetingTrigger> {
        val since = now.minus(lookback)
        val found = disclosures(m, since, now, scope) + news(m, since, now, scope)
        if (!inSession) return found
        return found + priceMoves(m, sessionDate, now, positions) + listOfNotNull(indexMove(m, sessionDate, now))
    }

    /** 판단 보류가 아니고 큰 영향(`materiality: high`)인 공시 판정. */
    private fun disclosures(
        m: Market,
        since: Instant,
        now: Instant,
        scope: Set<Symbol>,
    ): List<MeetingTrigger> =
        messages
            .disclosuresSince(since)
            .filter { it.market == m && it.symbol?.let { s -> s in scope } == true && !it.withheld && !it.createdAt.isAfter(now) }
            .mapNotNull { msg ->
                val a = DisclosureAssessment.fromPayload(msg.payload) ?: return@mapNotNull null
                if (a.materiality != Materiality.HIGH) return@mapNotNull null
                MeetingTrigger(
                    UUID.randomUUID(),
                    m,
                    MeetingTriggerKind.DISCLOSURE,
                    msg.symbol,
                    null,
                    "disclosure:${msg.id}",
                    mapOf(
                        "messageId" to msg.id,
                        "impact" to a.impact.wire,
                        "probability" to msg.probability,
                        "materiality" to a.materiality.wire,
                        "category" to a.category.wire,
                    ),
                    msg.createdAt,
                )
            }

    /**
     * 새 사건 묶음(지금 방식, 소급 아님)의 첫 기사에 주 판정자의 판정이 있고, 판단 보류·늦음·소급이 아니며, 호재나 악재이고,
     * 확률이 [EventMeetingLimits.newsMinProbability] 이상인 것. 사건 시각은 묶음이 열린 때와 판정이 끝난 때 가운데 늦은 쪽이다.
     */
    private fun news(
        m: Market,
        since: Instant,
        now: Instant,
        scope: Set<Symbol>,
    ): List<MeetingTrigger> {
        val opened =
            clusters
                .openedSince(since, ClusterKindView.NEWS, false)
                .filter { it.market == m && it.symbol != null && it.symbol in scope && !it.firstBackfill }
        if (opened.isEmpty()) return emptyList()
        val primary = judgments.primaryModelId()
        val byArticle = judgments.forArticles(opened.map { it.firstArticleId }.distinct())
        return opened.mapNotNull { c ->
            val j =
                byArticle[c.firstArticleId]
                    .orEmpty()
                    .filter {
                        it.modelId == primary &&
                            it.targetMarket == m &&
                            it.targetSymbol == c.symbol &&
                            !it.withheld &&
                            !it.late &&
                            !it.backfill &&
                            it.verdict != VerdictView.NEUTRAL &&
                            it.probability >= limits.newsMinProbability &&
                            !it.judgedAt.isAfter(now)
                    }.maxWithOrNull(compareBy({ it.probability }, { it.judgedAt }))
                    ?: return@mapNotNull null
            MeetingTrigger(
                UUID.randomUUID(),
                m,
                MeetingTriggerKind.NEWS,
                c.symbol,
                null,
                "cluster:${c.id}",
                mapOf(
                    "clusterId" to c.id,
                    "articleId" to c.firstArticleId,
                    "judgmentId" to j.id,
                    "verdict" to j.verdict.name,
                    "probability" to j.probability,
                ),
                maxOf(c.createdAt, j.judgedAt),
            )
        }
    }

    /** TEAM 보유 종목의 마지막 가격(엔진이 쓴다)이 전일 종가 대비 [EventMeetingLimits.priceMove] 단계를 새로 넘었을 때. */
    private fun priceMoves(
        m: Market,
        sessionDate: LocalDate,
        now: Instant,
        positions: List<PositionView>,
    ): List<MeetingTrigger> =
        positions.filter { it.market == m }.mapNotNull { p ->
            val symbol = runCatching { Symbol(p.symbol) }.getOrNull() ?: return@mapNotNull null
            val last = p.lastPrice?.takeIf { it.signum() > 0 } ?: return@mapNotNull null
            val previous =
                runCatching { market.dailyBars(symbol, m, sessionDate.minusDays(BAR_DAYS), sessionDate) }
                    .getOrDefault(emptyList())
                    .filter { it.date.isBefore(sessionDate) }
                    .maxByOrNull { it.date }
                    ?.close
                    ?.takeIf { it.signum() > 0 }
                    ?: return@mapNotNull null
            val rate = (last - previous).divide(previous, MathContext.DECIMAL64)
            val band = EventMeetingService.moveBand(rate, limits.priceMove)
            if (band == 0) return@mapNotNull null
            MeetingTrigger(
                UUID.randomUUID(),
                m,
                MeetingTriggerKind.PRICE_MOVE,
                symbol,
                null,
                "price:${symbol.value}@$sessionDate:${signed(band)}",
                mapOf("lastPrice" to last, "previousClose" to previous, "changeRate" to rate.round(RATE)),
                now,
            )
        }

    /** 그 시장의 대표 지수(국내 KOSPI, 미국 S&P 500)가 전일 대비 [EventMeetingLimits.indexMove] 단계를 새로 넘었을 때. 오늘 값만 본다. */
    private fun indexMove(
        m: Market,
        sessionDate: LocalDate,
        now: Instant,
    ): MeetingTrigger? {
        val id = REPRESENTATIVE_INDEX.getValue(m)
        val quote = runCatching { market.indexBoard() }.getOrDefault(emptyList()).firstOrNull { it.id == id } ?: return null
        val rate = quote.changeRate ?: return null
        val asOf = quote.asOf ?: return null
        if (MarketSessions.tradingDateOf(m, asOf) != sessionDate) return null
        val band = EventMeetingService.moveBand(rate, limits.indexMove)
        if (band == 0) return null
        return MeetingTrigger(
            UUID.randomUUID(),
            m,
            MeetingTriggerKind.INDEX_MOVE,
            null,
            id,
            "index:$id@$sessionDate:${signed(band)}",
            mapOf("value" to quote.value, "changeRate" to rate, "asOf" to asOf),
            now,
        )
    }

    private fun signed(band: Int): String = if (band > 0) "+$band" else band.toString()

    companion object {
        /** 지수판(`MarketQuery.indexBoard`)의 ID. ADR-0038 2절. */
        val REPRESENTATIVE_INDEX: Map<Market, String> = mapOf(Market.KR to "KOSPI", Market.US to "SP500")

        private const val BAR_DAYS = 14L
        private val RATE = MathContext(6)
    }
}
