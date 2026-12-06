package com.traid.agent.command.application

import com.traid.agent.command.domain.entity.AgentMessage
import com.traid.agent.command.domain.entity.MeetingTrigger
import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.service.EventMeetingService
import com.traid.agent.command.domain.vo.DisclosureAssessment
import com.traid.agent.command.domain.vo.EventMeetingLimits
import com.traid.agent.command.domain.vo.InputKind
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
import java.math.BigDecimal
import java.math.MathContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 회의 사건을 찾는다(ADR-0038 2절). 다른 컨텍스트는 query 인터페이스로만 읽는다.
 * 모두 [scope](엔진과 같은 대상 종목과 TEAM 보유 종목) 안의 종목만 본다. 가격·지수 사건은 정규장 안에서만 찾는다.
 * 이미 기록한 사건을 거르는 것과 상한은 부르는 쪽([TeamMeetingUseCase], [EventMeetingService])이 맡는다.
 * [MeetingTrigger.values]에는 사건을 정한 값과 그때 적용한 기준값을 같이 남긴다.
 */
class MeetingTriggerScanner(
    private val messages: AgentMessageRepository,
    private val clusters: EventClusterQuery,
    private val judgments: JudgmentQuery,
    private val market: MarketQuery,
    private val limits: EventMeetingLimits,
    private val lookback: Duration,
) {
    /** (시장, 종목, 매매일)의 전일 종가. 매매일이 바뀌면 지운다. 1분마다 보유 종목마다 일봉을 받지 않으려고 둔다. */
    private val previousCloses = ConcurrentHashMap<Triple<Market, Symbol, LocalDate>, BigDecimal>()

    /** 전일 종가를 받지 못한 (시장, 종목)을 다시 부를 수 있는 시각. */
    private val retryAt = ConcurrentHashMap<Pair<Market, Symbol>, Instant>()

    fun scan(
        m: Market,
        sessionDate: LocalDate,
        now: Instant,
        inSession: Boolean,
        scope: Set<Symbol>,
        positions: List<PositionView>,
    ): List<MeetingTrigger> {
        val since = now.minus(lookback)
        val held = positions.filter { it.market == m }.mapNotNull { runCatching { Symbol(it.symbol) }.getOrNull() }.toSet()
        val found = disclosures(m, since, now, scope, held) + news(m, since, now, scope, held)
        if (!inSession) return found
        return found + priceMoves(m, sessionDate, now, positions) + listOfNotNull(indexMove(m, sessionDate, now))
    }

    /**
     * 판단 보류·늦음이 아니고 큰 영향(`materiality: high`)인 공시 판정. 늦음은 뉴스처럼 뺀다(CLAUDE.md AI 판정 규칙).
     * 오래됨(STALE)은 판정한 때가 아니라 공시가 나온 때(공시 묶음의 첫 기사 발행 시각)부터 잰다.
     */
    private fun disclosures(
        m: Market,
        since: Instant,
        now: Instant,
        scope: Set<Symbol>,
        held: Set<Symbol>,
    ): List<MeetingTrigger> {
        val found =
            messages
                .disclosuresSince(since)
                .filter {
                    it.market == m && it.symbol?.let { s -> s in scope } == true && !it.withheld && !it.late && !it.createdAt.isAfter(now)
                }.mapNotNull { msg ->
                    val a = DisclosureAssessment.fromPayload(msg.payload)
                    if (a?.materiality == Materiality.HIGH) msg to a else null
                }
        if (found.isEmpty()) return emptyList()
        val published = publishedAt(found.map { it.first })
        return found.map { (msg, a) ->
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
                    "threshold" to msg.threshold,
                    "minMateriality" to Materiality.HIGH.wire,
                    "publishedAt" to published[msg.id],
                ),
                msg.createdAt,
                occurredAt = published[msg.id] ?: msg.createdAt,
                holding = msg.symbol in held,
            )
        }
    }

    /** 공시 판정이 입력으로 단 공시 묶음의 첫 기사 발행 시각. 묶음을 읽지 못하면 판정 입력의 발행 시각을 쓴다. */
    private fun publishedAt(found: List<AgentMessage>): Map<UUID, Instant> {
        val clusterOf =
            found.associate { msg ->
                msg.id to
                    msg.inputs
                        .firstOrNull { it.kind == InputKind.CLUSTER }
                        ?.ref
                        ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            }
        val byCluster =
            runCatching { clusters.clusters(clusterOf.values.filterNotNull().distinct()) }
                .getOrDefault(emptyList())
                .associate { it.id to it.firstPublishedAt }
        return found
            .mapNotNull { msg ->
                val at =
                    clusterOf[msg.id]?.let { byCluster[it] }
                        ?: (msg.inputSnapshot["published_at"] as? String)?.let { runCatching { Instant.parse(it) }.getOrNull() }
                at?.let { msg.id to it }
            }.toMap()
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
        held: Set<Symbol>,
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
                    "threshold" to limits.newsMinProbability,
                ),
                maxOf(c.createdAt, j.judgedAt),
                holding = c.symbol in held,
            )
        }
    }

    /** TEAM 보유 종목의 마지막 가격(엔진이 쓴다)이 전일 종가 대비 [EventMeetingLimits.priceMove] 단계를 새로 넘었을 때. */
    private fun priceMoves(
        m: Market,
        sessionDate: LocalDate,
        now: Instant,
        positions: List<PositionView>,
    ): List<MeetingTrigger> {
        previousCloses.keys.removeIf { it.first == m && it.third != sessionDate }
        return positions.filter { it.market == m }.mapNotNull { p ->
            val symbol = runCatching { Symbol(p.symbol) }.getOrNull() ?: return@mapNotNull null
            val last = p.lastPrice?.takeIf { it.signum() > 0 } ?: return@mapNotNull null
            val previous = previousClose(m, symbol, sessionDate, now) ?: return@mapNotNull null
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
                mapOf(
                    "lastPrice" to last,
                    "previousClose" to previous,
                    "changeRate" to rate.round(RATE),
                    "priceMove" to limits.priceMove,
                    "step" to band,
                ),
                now,
                holding = true,
            )
        }
    }

    /**
     * 그 매매일 앞 마지막 완결 일봉의 종가. (종목, 매매일)마다 한 번만 받는다. 토스 일봉은 최신 봉부터 오고, 봉의 날짜는 timestamp를
     * 그 시장 시간대로 바꾼 날짜다(external-apis.md). 히트맵과 같이 최근 5개만 받는다. 실패하거나 전일 종가가 없으면 그 종목은
     * [RETRY_AFTER] 동안 다시 부르지 않는다(히트맵 시세와 같은 10분).
     */
    private fun previousClose(
        m: Market,
        symbol: Symbol,
        sessionDate: LocalDate,
        now: Instant,
    ): BigDecimal? {
        val key = Triple(m, symbol, sessionDate)
        previousCloses[key]?.let { return it }
        val wait = retryAt[m to symbol]
        if (wait != null && now.isBefore(wait)) return null
        val close =
            runCatching { market.instrumentCandlePage(symbol, "1d", PREVIOUS_CLOSE_BARS) }
                .getOrNull()
                ?.candles
                ?.map { MarketSessions.tradingDateOf(m, it.time) to it.close }
                ?.filter { (date, _) -> date.isBefore(sessionDate) }
                ?.maxByOrNull { it.first }
                ?.second
                ?.takeIf { it.signum() > 0 }
        if (close == null) {
            retryAt[m to symbol] = now.plus(RETRY_AFTER)
            return null
        }
        retryAt.remove(m to symbol)
        previousCloses[key] = close
        return close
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
            mapOf("value" to quote.value, "changeRate" to rate, "asOf" to asOf, "indexMove" to limits.indexMove, "step" to band),
            now,
            holding = true,
        )
    }

    private fun signed(band: Int): String = if (band > 0) "+$band" else band.toString()

    companion object {
        /** 지수판(`MarketQuery.indexBoard`)의 ID. ADR-0038 2절. */
        val REPRESENTATIVE_INDEX: Map<Market, String> = mapOf(Market.KR to "KOSPI", Market.US to "SP500")

        /** 토스 일봉 count. 히트맵이 전일 종가를 구하는 수와 같다(external-apis.md "히트맵 시세"). */
        private const val PREVIOUS_CLOSE_BARS = 5
        private val RETRY_AFTER: Duration = Duration.ofMinutes(10)
        private val RATE = MathContext(6)
    }
}
