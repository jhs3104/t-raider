package com.traid.trading.infra.persistence

import com.traid.common.Instrument
import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.common.zone
import com.traid.trading.command.application.IndexMembershipSource
import com.traid.trading.command.application.JudgmentSource
import com.traid.trading.command.application.MoodSource
import com.traid.trading.command.application.OpinionSource
import com.traid.trading.command.application.Quote
import com.traid.trading.command.application.StoredJudgmentHistory
import com.traid.trading.command.application.ThresholdRead
import com.traid.trading.command.application.ThresholdSource
import com.traid.trading.command.application.WatchlistSource
import com.traid.trading.command.domain.service.SymbolForm
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.MoodInput
import com.traid.trading.command.domain.vo.MoodState
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.ThresholdSample
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant

/**
 * 판정 입력. 읽는 곳은 DB 계약 뷰 `trading_judgment_v` 하나다 (ADR-0018).
 * 시점 기준이다: 판정이 끝난 시각이 [asOf]보다 늦은 것은 돌려주지 않는다.
 * 매매에 쓸 수 있는 판정만 나간다: 주 판정 모델, 판단 보류 아님, 늦은 판정 아님, 소급 아님, 매매 가능, 기간 안.
 *
 * 판단 보류는 판정할 때 app이 적용한 기준값으로 정해 저장한 값(`withheld`)만 믿는다. 엔진은 기준값 설정을 따로 갖지 않는다.
 * 저장된 값이 없는 옛 행(null)은 판단 보류로 보고 매매에 쓰지 않는다.
 * `outcome`은 기준일 일봉이 확정된 뒤에야 채워지므로 방금 난 판정에는 없다. 매매 가능 여부는 그때
 * 기준 가격 시각의 가장 이른 후보(발행 뒤 첫 시가 또는 종가)보다 먼저 끝났는지로 보수적으로 판단한다
 * (휴장일이 끼면 실제 기준 시각은 더 늦으므로 놓치는 쪽으로만 틀린다).
 */
class ViewJudgmentSource(
    private val jdbc: JdbcTemplate,
    private val primaryModel: String,
) : JudgmentSource,
    StoredJudgmentHistory,
    ThresholdSource {
    override fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput> = read(notBefore, asOf)

    override fun nasdaqChangePct(asOf: Instant): IndicatorReading? =
        jdbc
            .query(
                """select observed_at, change_rate from trading_indicator_v
                   where indicator_id = ? and observed_at <= ? and change_rate is not null
                   order by observed_at desc limit 1""",
                {
                    rs,
                    _,
                    ->
                    IndicatorReading(rs.getBigDecimal("change_rate").multiply(HUNDRED), rs.getTimestamp("observed_at").toInstant())
                },
                NASDAQ_INDICATOR,
                Timestamp.from(asOf),
            ).firstOrNull()

    override fun nasdaqReadings(
        from: Instant,
        to: Instant,
    ): List<IndicatorReading> =
        jdbc.query(
            """select observed_at, change_rate from trading_indicator_v
               where indicator_id = ? and observed_at >= ? and observed_at <= ? and change_rate is not null order by observed_at""",
            { rs, _ -> IndicatorReading(rs.getBigDecimal("change_rate").multiply(HUNDRED), rs.getTimestamp("observed_at").toInstant()) },
            NASDAQ_INDICATOR,
            Timestamp.from(from),
            Timestamp.from(to),
        )

    /** 가장 최근 판정이 끝난 시각(조건과 상관없이 주 판정 모델의 것). 입력이 낡았는지 보는 데 쓴다. */
    fun latestJudgedAt(asOf: Instant): Instant? =
        jdbc
            .query(
                "select max(judged_at) from trading_judgment_v where model_id = ? and judged_at <= ?",
                { rs, _ -> rs.getTimestamp(1)?.toInstant() },
                primaryModel,
                Timestamp.from(asOf),
            ).firstOrNull()

    fun latestNasdaqAt(asOf: Instant): Instant? = nasdaqChangePct(asOf)?.observedAt

    /**
     * 주 판정자의 기준값 두 가지: app이 남긴 값(`trading_judgment_threshold_v`, 갱신 시각 updated_at)과 그 모델의 가장 최근 판정에
     * 저장된 값(판정 시각 judged_at). 어느 쪽이 더 새로운지는 도메인이 고른다. 읽는 데 실패하면 [ThresholdRead.Failed]다.
     */
    override fun read(modelId: String): ThresholdRead =
        try {
            val published =
                jdbc
                    .query(
                        "select threshold, updated_at from trading_judgment_threshold_v where model_id = ?",
                        { rs, _ -> ThresholdSample(rs.getBigDecimal(1), rs.getTimestamp(2).toInstant()) },
                        modelId,
                    ).firstOrNull()
            val judged =
                jdbc
                    .query(
                        """select threshold, judged_at from trading_judgment_v where model_id = ? and threshold is not null
                           order by judged_at desc limit 1""",
                        { rs, _ -> ThresholdSample(rs.getBigDecimal(1), rs.getTimestamp(2).toInstant()) },
                        modelId,
                    ).firstOrNull()
            ThresholdRead.Samples(published, judged)
        } catch (e: Exception) {
            ThresholdRead.Failed(e.javaClass.simpleName)
        }

    private fun read(
        from: Instant,
        to: Instant,
    ): List<JudgmentInput> =
        jdbc
            .query(
                """select judgment_id, symbol, market, model_id, verdict, probability, judged_at, published_at, late, backfill,
                          article_backfill, withheld, outcome_actionable
                   from trading_judgment_v
                   where model_id = ? and judged_at >= ? and judged_at <= ? and symbol <> ''
                     and late = false and backfill = false and article_backfill = false and withheld = false
                   order by judged_at, judgment_id""",
                ROW,
                primaryModel,
                Timestamp.from(from),
                Timestamp.from(to),
            ).map { it.toInput() }
            .filter { !it.withheld && it.actionable }

    private class Row(
        val id: String,
        val symbol: String,
        val market: Market,
        val modelId: String,
        val verdict: String,
        val probability: BigDecimal,
        val judgedAt: Instant,
        val publishedAt: Instant,
        val late: Boolean,
        val backfill: Boolean,
        val withheld: Boolean?,
        val outcomeActionable: Boolean?,
    )

    private fun Row.toInput(): JudgmentInput =
        JudgmentInput(
            id = id,
            symbol = Symbol(symbol),
            market = market,
            direction = JudgmentDirection.valueOf(verdict),
            probability = probability,
            modelId = modelId,
            decidedAt = judgedAt,
            withheld = withheld != false,
            late = late,
            backfill = backfill,
            actionable = outcomeActionable ?: judgedBeforeEarliestReference(),
        )

    private fun Row.judgedBeforeEarliestReference(): Boolean = judgedAt.isBefore(earliestReferenceTime(market, publishedAt))

    companion object {
        /** 지표 이력에서 나스닥100의 id(글로벌 지표는 "global:" + 이름). */
        const val NASDAQ_INDICATOR = "global:NASDAQ100"
        private val HUNDRED = BigDecimal(100)

        /** 발행 시각 뒤 가장 이른 기준 가격 시각: 시가 전이면 그날 시가, 장중이면 그날 종가, 마감 뒤면 다음 날 시가. */
        fun earliestReferenceTime(
            market: Market,
            publishedAt: Instant,
        ): Instant {
            val date = MarketSessions.tradingDateOf(market, publishedAt)
            val (open, close) = MarketSessions.regularSession(market, date)
            val at = publishedAt.atZone(market.zone())
            return when {
                at.isBefore(open) -> open.toInstant()
                at.isBefore(close) -> close.toInstant()
                else -> MarketSessions.regularSession(market, date.plusDays(1)).first.toInstant()
            }
        }

        private val ROW =
            RowMapper<Row> { rs, _ ->
                Row(
                    rs.getString("judgment_id"),
                    rs.getString("symbol"),
                    Market.valueOf(rs.getString("market")),
                    rs.getString("model_id"),
                    rs.getString("verdict"),
                    rs.getBigDecimal("probability"),
                    rs.getTimestamp("judged_at").toInstant(),
                    rs.getTimestamp("published_at").toInstant(),
                    rs.getBoolean("late"),
                    rs.getBoolean("backfill"),
                    rs.getObject("withheld")?.let { rs.getBoolean("withheld") },
                    rs.getObject("outcome_actionable")?.let { rs.getBoolean("outcome_actionable") },
                )
            }
    }
}

/** 관심 종목. 읽는 곳은 DB 계약 뷰 `trading_watchlist_v` 하나다. */
class ViewWatchlistSource(
    private val jdbc: JdbcTemplate,
) : WatchlistSource {
    override fun watchlist(): List<Instrument> =
        jdbc.query("select symbol, market, name from trading_watchlist_v order by symbol") { rs, _ ->
            Instrument(Symbol(rs.getString("symbol")), Market.valueOf(rs.getString("market")), rs.getString("name"))
        }
}

/** 지표 이력. 읽는 곳은 DB 계약 뷰 `trading_indicator_v` 하나다. */
class ViewIndicatorSource(
    private val jdbc: JdbcTemplate,
) {
    /** 그 지표의 가장 최근 값과 그 값의 시각. 시각을 그대로 담아서 낡았는지 읽는 쪽이 판단한다. */
    fun latest(indicatorId: String): Quote? =
        jdbc
            .query(
                "select observed_value, observed_at from trading_indicator_v where indicator_id = ? order by observed_at desc limit 1",
                { rs, _ -> Quote(rs.getBigDecimal(1), rs.getTimestamp(2).toInstant()) },
                indicatorId,
            ).firstOrNull()

    /** 원/달러 환율의 마지막 기록. 토스 환율을 못 받을 때의 대비책이다. */
    fun usdKrw(): Quote? = latest(USD_KRW_INDICATOR)

    companion object {
        const val USD_KRW_INDICATOR = "global:USD_KRW"
    }
}

/**
 * 지수 구성 종목. 읽는 곳은 DB 계약 뷰 `trading_index_member_v` 하나다 (ADR-0018 보강 5).
 * 종목 코드는 판정과 같은 모양으로 맞춘다([SymbolForm]): 국내 6자리, 미국 클래스 구분자는 점(BRK.B).
 * 모양이 맞지 않는 줄은 버린다. 읽지 못하면 예외를 던지고, 부르는 쪽이 "없음"으로 본다.
 */
class ViewIndexMembershipSource(
    private val jdbc: JdbcTemplate,
) : IndexMembershipSource {
    private class Row(
        val indexId: String,
        val market: Market,
        val symbol: String,
        val name: String,
        val weight: Double?,
        val asOf: java.time.LocalDate?,
        val refreshedAt: Instant,
    )

    override fun read(): IndexMembership {
        val rows =
            jdbc.query(
                "select index_id, market, symbol, name, weight, as_of, refreshed_at from trading_index_member_v order by index_id, symbol",
            ) { rs, _ ->
                Row(
                    rs.getString("index_id"),
                    Market.valueOf(rs.getString("market")),
                    rs.getString("symbol"),
                    rs.getString("name") ?: "",
                    rs.getObject("weight")?.let { rs.getDouble("weight") },
                    rs.getDate("as_of")?.toLocalDate(),
                    rs.getTimestamp("refreshed_at").toInstant(),
                )
            }
        val sets =
            rows.groupBy { it.indexId }.map { (indexId, list) ->
                val members =
                    list.mapNotNull { r ->
                        SymbolForm.normalize(r.market, r.symbol)?.let { IndexMember(indexId, r.market, it, r.name, r.weight) }
                    }
                IndexMemberSet(indexId, list.first().market, list.minOf { it.refreshedAt }, list.first().asOf, members)
            }
        return IndexMembership(sets)
    }
}

/**
 * 매매 의견. 읽는 곳은 DB 계약 뷰 `trading_opinion_v` 하나다 (ADR-0021 10절). agent 패키지를 import하지 않고 뷰의 문자열을
 * trading의 enum([OpinionAction])으로 바꾼다. 시점 기준이다: 의견 시각이 [asOf]보다 늦은 것은 돌려주지 않는다.
 * 모르는 방향(새 값)은 버린다: 매수로 읽힐 수 있는 것은 정확히 `buy`뿐이다.
 */
class ViewOpinionSource(
    private val jdbc: JdbcTemplate,
) : OpinionSource {
    override fun opinions(
        notBefore: Instant,
        asOf: Instant,
    ): List<OpinionInput> =
        jdbc
            .query(
                """select message_id, symbol, market, model_id, prompt_version, action, probability, threshold, withheld, late, decided_at,
                          trigger_cluster_id
                   from trading_opinion_v
                   where decided_at >= ? and decided_at <= ?
                   order by decided_at, message_id""",
                { rs, _ ->
                    val action =
                        when (rs.getString("action")) {
                            "buy" -> OpinionAction.BUY
                            "sell" -> OpinionAction.SELL
                            "hold" -> OpinionAction.HOLD
                            else -> null
                        }
                    val symbol = runCatching { Symbol(rs.getString("symbol")) }.getOrNull()
                    val market = runCatching { Market.valueOf(rs.getString("market")) }.getOrNull()
                    if (action == null || symbol == null || market == null) {
                        null
                    } else {
                        OpinionInput(
                            id = rs.getString("message_id"),
                            symbol = symbol,
                            market = market,
                            modelId = rs.getString("model_id"),
                            promptVersion = rs.getString("prompt_version"),
                            action = action,
                            probability = rs.getBigDecimal("probability"),
                            threshold = rs.getBigDecimal("threshold"),
                            withheld = rs.getBoolean("withheld"),
                            late = rs.getBoolean("late"),
                            decidedAt = rs.getTimestamp("decided_at").toInstant(),
                            triggerClusterId = rs.getString("trigger_cluster_id"),
                        )
                    }
                },
                Timestamp.from(notBefore),
                Timestamp.from(asOf),
            ).filterNotNull()
}

/**
 * 시장 분위기. 읽는 곳은 DB 계약 뷰 `trading_mood_v` 하나다 (ADR-0021 10절). 시점 기준이다(decided_at <= asOf).
 * 지금 매매일 근처(두 시장의 날짜 중 이른 날의 전날부터)의 분위기를 낸다. 어느 것을 쓸지(오늘 매매일, 프롬프트 버전)는 도메인의 관문이 정한다.
 * 모르는 상태는 unknown으로 읽는다(관문에서 `mood_unavailable`).
 */
class ViewMoodSource(
    private val jdbc: JdbcTemplate,
) : MoodSource {
    override fun moods(asOf: Instant): List<MoodInput> {
        val from = Market.entries.minOf { MarketSessions.tradingDateOf(it, asOf) }.minusDays(1)
        return jdbc
            .query(
                """select message_id, market, session_date, prompt_version, state, late, decided_at
                   from trading_mood_v
                   where decided_at <= ? and session_date >= ?
                   order by decided_at, message_id""",
                { rs, _ ->
                    val market = runCatching { Market.valueOf(rs.getString("market")) }.getOrNull()
                    if (market == null) {
                        null
                    } else {
                        MoodInput(
                            id = rs.getString("message_id"),
                            market = market,
                            sessionDate = rs.getDate("session_date").toLocalDate(),
                            promptVersion = rs.getString("prompt_version"),
                            state =
                                when (rs.getString("state")) {
                                    "risk_on" -> MoodState.RISK_ON
                                    "neutral" -> MoodState.NEUTRAL
                                    "risk_off" -> MoodState.RISK_OFF
                                    else -> MoodState.UNKNOWN
                                },
                            late = rs.getBoolean("late"),
                            decidedAt = rs.getTimestamp("decided_at").toInstant(),
                        )
                    }
                },
                Timestamp.from(asOf),
                java.sql.Date.valueOf(from),
            ).filterNotNull()
    }
}
