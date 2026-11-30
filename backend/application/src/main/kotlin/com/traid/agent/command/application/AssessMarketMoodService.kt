package com.traid.agent.command.application

import com.traid.agent.command.domain.repository.AgentMessageRepository
import com.traid.agent.command.domain.repository.AgentRejectionRepository
import com.traid.agent.command.domain.service.MarketMoodService
import com.traid.agent.command.domain.service.MoodScoreService
import com.traid.agent.command.domain.vo.AgentKind
import com.traid.agent.command.domain.vo.AgentPrompts
import com.traid.agent.command.domain.vo.IndicatorPoint
import com.traid.agent.command.domain.vo.MoodLlmReading
import com.traid.agent.command.domain.vo.MoodReadings
import com.traid.agent.command.domain.vo.RejectionReason
import com.traid.agent.command.domain.vo.TriggerKind
import com.traid.common.CanonicalJson
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.sha256Hex
import com.traid.common.zone
import com.traid.market.query.IndicatorHistoryQuery
import com.traid.news.query.ArticleQuery
import com.traid.news.query.ClusterKindView
import com.traid.news.query.EventClusterQuery
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 한 시장의 이번 실행 결과. */
data class MoodRunResult(
    val market: Market,
    val sessionDate: LocalDate?,
    val outcome: String,
)

/**
 * 시장 분위기 (ADR-0021 7절). 시장마다 그 매매일에 하루 한 번, 규칙 점수(`mood-score-v1`)와 LLM 해석(`mood-v1`)을 고정 공식으로 합친다.
 * 1분마다 불러도 된다: 만들 시각이 되지 않았거나 이미 있으면 아무것도 하지 않는다.
 * LLM이 실패하면 정규장 시작 10분 전까지 다음 실행에서 다시 부르고, 그 뒤에는 LLM 없이 만든다.
 */
class AssessMarketMoodService(
    private val llm: AgentLlm,
    private val indicators: IndicatorHistoryQuery,
    private val clusters: EventClusterQuery,
    private val articles: ArticleQuery,
    private val messages: AgentMessageRepository,
    private val rejections: AgentRejectionRepository,
    private val calendar: MarketCalendar,
    private val settings: AgentSettings,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(AssessMarketMoodService::class.java)
    private val caller = AgentCaller(llm, rejections, clock)
    private val prompt = AgentPrompts.MOOD

    /** (시장, 매매일)마다 처음 시도한 시각. 만들 시각에서 [CATCH_UP_AFTER]가 지나 처음 시도했으면 놓쳤던 것이다(앱이 꺼져 있었다). */
    private val firstAttempt = ConcurrentHashMap<Pair<Market, LocalDate>, Instant>()

    fun runDue(): List<MoodRunResult> =
        Market.entries.map { m ->
            runCatching {
                runFor(m)
            }.getOrElse {
                // 스택을 남겨야 원인을 찾는다. 같은 오류가 1분마다 나므로 앞부분만 남긴다(값·키는 들어 있지 않다).
                log.warn(
                    "mood run failed for {}: {} at {}",
                    m,
                    it.javaClass.simpleName,
                    it.stackTrace.take(STACK_FRAMES).joinToString(" <- "),
                )
                MoodRunResult(m, null, "failed: ${it.javaClass.simpleName}")
            }
        }

    /** 그 시장의 분위기를 만들 때가 됐으면 만든다. */
    fun runFor(market: Market): MoodRunResult {
        val now = clock.instant()
        val date = MarketSessions.tradingDateOf(market, now)
        if (!tradingDay(market, date)) return MoodRunResult(market, date, "holiday")
        val (openZ, closeZ) = MarketSessions.regularSession(market, date)
        val open = openZ.toInstant()
        val scheduled = scheduledAt(market, date, openZ)
        if (now.isBefore(scheduled)) return MoodRunResult(market, date, "not_yet")
        if (!now.isBefore(closeZ.toInstant())) return MoodRunResult(market, date, "session_over")
        if (messages.mood(market, date, prompt.version) != null) return MoodRunResult(market, date, "exists")
        val first = firstAttempt.computeIfAbsent(market to date) { now }
        val trigger = if (Duration.between(scheduled, first) > CATCH_UP_AFTER) TriggerKind.CATCH_UP else TriggerKind.SCHEDULE

        val readings = readings(market, date, now)
        val numeric = MoodScoreService.numeric(market, now, readings)
        val news = news(market, open, now)
        val user =
            mapOf(
                "market" to market.name,
                "session_date" to date.toString(),
                "news" to news.map { it.second },
            )
        val hash = sha256Hex(CanonicalJson.write(user))
        val deadline = open.minus(settings.llmDeadlineBeforeOpen)
        var reading: MoodLlmReading? = null
        var latency: Int? = null
        var asked = false
        if (llm.enabled) {
            asked = true
            when (val r = caller.call(AgentKind.MARKET_MOOD, prompt, AgentWork.MOOD, user, market, null, "${market.name}@$date", hash)) {
                is AgentCall.Ok -> {
                    reading = MoodLlmReading.from(r.valid)
                    latency = r.latencyMs
                }
                is AgentCall.Rejected ->
                    // 마감 전이면 다음 실행(1분 뒤)에서 다시 부른다. 마감이 지났으면 LLM 없이 만든다.
                    if (now.isBefore(deadline)) return MoodRunResult(market, date, "llm_retry:${r.reason.wire}")
            }
        }
        val snapshot =
            mapOf(
                "llm" to if (asked) user else null,
                "indicators" to
                    numeric.components.flatMap { it.observations }.distinct().map {
                        mapOf("id" to it.indicatorId, "observedAt" to it.observedAt, "value" to it.value, "changeRate" to it.changeRate)
                    },
                "lastUsCloseAt" to readings.lastUsCloseAt,
            )
        val message =
            MarketMoodService.message(
                UUID.randomUUID(),
                market,
                date,
                llm.modelId,
                numeric,
                reading,
                settings.moodThreshold,
                open,
                trigger,
                news.map { it.first },
                snapshot,
                latency,
                clock.instant(),
            )
        return try {
            if (messages.insert(message)) MoodRunResult(market, date, "saved:${message.label}") else MoodRunResult(market, date, "exists")
        } catch (e: Exception) {
            log.warn("mood not saved for {} {}: {}", market, date, e.javaClass.simpleName)
            caller.reject(AgentKind.MARKET_MOOD, prompt, market, null, "${market.name}@$date", hash, RejectionReason.SAVE_FAILED, null)
            MoodRunResult(market, date, "save_failed")
        }
    }

    /** 만들 시각: 국내는 거래일 08:30(서울), 미국은 정규장 시작 60분 전(뉴욕 08:30). */
    fun scheduledAt(
        market: Market,
        date: LocalDate,
        open: ZonedDateTime = MarketSessions.regularSession(market, date).first,
    ): Instant =
        when (market) {
            Market.KR -> ZonedDateTime.of(date, settings.krMoodAt, market.zone()).toInstant()
            Market.US -> open.toInstant().minus(settings.usBeforeOpen)
        }

    private fun readings(
        market: Market,
        date: LocalDate,
        now: Instant,
    ): MoodReadings {
        fun read(
            id: String,
            at: Instant,
        ): IndicatorPoint? =
            runCatching {
                indicators.latestAtOrBefore(id, at)
            }.getOrNull()?.let { IndicatorPoint(it.indicatorId, it.observedAt, it.value, it.changeRate) }
        val lastUsClose = lastUsCloseBefore(now)
        if (market == Market.US) {
            return MoodReadings(read(MoodScoreService.NASDAQ, now), lastUsClose, vix = read(MoodScoreService.VIX, now))
        }
        val seoul = market.zone()
        val prev = previousTradingDay(Market.KR, date)
        val nightStart = ZonedDateTime.of(prev, LocalTime.of(18, 0), seoul).toInstant()
        val nightEnd = ZonedDateTime.of(date, LocalTime.of(7, 0), seoul).toInstant()
        return MoodReadings(
            nasdaq = read(MoodScoreService.NASDAQ, now),
            lastUsCloseAt = lastUsClose,
            nightFutures = read(MoodScoreService.NIGHT_FUTURES, minOf(now, nightEnd)),
            nightWindow = nightStart to nightEnd,
            vix = read(MoodScoreService.VIX, now),
            usdKrwNow = read(MoodScoreService.USD_KRW, now),
            usdKrwDayAgo = read(MoodScoreService.USD_KRW, now.minus(Duration.ofHours(24))),
        )
    }

    /** 마지막으로 끝난 미국 정규장의 마감 시각. */
    fun lastUsCloseBefore(now: Instant): Instant {
        var d = MarketSessions.tradingDateOf(Market.US, now)
        repeat(MAX_LOOKBACK_DAYS) {
            val close = MarketSessions.regularSession(Market.US, d).second.toInstant()
            if (!close.isAfter(now) && tradingDay(Market.US, d)) return close
            d = d.minusDays(1)
        }
        return MarketSessions.regularSession(Market.US, d).second.toInstant()
    }

    private fun previousTradingDay(
        market: Market,
        date: LocalDate,
    ): LocalDate {
        var d = date.minusDays(1)
        repeat(MAX_LOOKBACK_DAYS) {
            if (tradingDay(market, d)) return d
            d = d.minusDays(1)
        }
        return d
    }

    private fun tradingDay(
        market: Market,
        date: LocalDate,
    ): Boolean = runCatching { calendar.isTradingDay(market, date) }.getOrElse { MarketCalendar.WEEKDAYS.isTradingDay(market, date) }

    /**
     * 시장 전체 뉴스의 새 묶음마다 첫 기사(제목, 요약 300자, 언론사, 시각). 최근 것부터 30개.
     * 국내 분위기는 국내와 미국, 미국 분위기는 미국 시장 전체 뉴스. 기간은 그 매매일 정규장 시작 18시간 전부터 지금까지.
     */
    private fun news(
        market: Market,
        open: Instant,
        now: Instant,
    ): List<Pair<Pair<UUID, UUID>, Map<String, Any?>>> {
        val markets = if (market == Market.KR) setOf(Market.KR, Market.US) else setOf(Market.US)
        val opened =
            runCatching { clusters.openedSince(open.minus(NEWS_WINDOW), ClusterKindView.NEWS, marketWide = true) }
                .getOrDefault(emptyList())
                .filter { it.market in markets && !it.firstPublishedAt.isAfter(now) && !it.firstBackfill }
                .sortedWith(compareByDescending<com.traid.news.query.EventClusterView> { it.firstPublishedAt }.thenBy { it.id })
                .take(MAX_NEWS)
        if (opened.isEmpty()) return emptyList()
        val texts = runCatching { articles.byIds(opened.map { it.firstArticleId }) }.getOrDefault(emptyList()).associateBy { it.id }
        return opened.mapNotNull { c ->
            val a = texts[c.firstArticleId] ?: return@mapNotNull null
            (c.id to a.id) to
                mapOf(
                    "title" to a.title,
                    "summary" to a.summary.take(SUMMARY_MAX),
                    "publisher" to a.publisher,
                    "published_at" to a.publishedAt.toString(),
                )
        }
    }

    companion object {
        val NEWS_WINDOW: Duration = Duration.ofHours(18)
        val CATCH_UP_AFTER: Duration = Duration.ofMinutes(5)
        const val MAX_NEWS = 30
        const val SUMMARY_MAX = 300
        private const val MAX_LOOKBACK_DAYS = 10
        private const val STACK_FRAMES = 40
    }
}
