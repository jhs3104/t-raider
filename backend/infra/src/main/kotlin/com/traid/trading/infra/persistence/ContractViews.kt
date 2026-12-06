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
import com.traid.trading.command.application.RecentJudgmentSource
import com.traid.trading.command.application.StoredJudgmentHistory
import com.traid.trading.command.application.TeamDecisionSource
import com.traid.trading.command.application.ThresholdRead
import com.traid.trading.command.application.ThresholdSource
import com.traid.trading.command.application.WatchlistSource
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
import com.traid.trading.command.domain.vo.TeamAction
import com.traid.trading.command.domain.vo.TeamDecisionInput
import com.traid.trading.command.domain.vo.ThresholdSample
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant

/**
 * ADR-0018: 읽는 곳은 계약 뷰 `trading_judgment_v` 하나다. 판정이 끝난 시각이 [asOf]보다 늦은 것은 돌려주지 않는다.
 * 매매에 쓸 수 있는 판정만 나간다: 주 판정 모델, 판단 보류·늦음·소급 아님, 매매 가능, 기간 안.
 * 판단 보류는 app이 저장한 `withheld`만 믿는다. 값이 없는 옛 행(null)은 판단 보류로 보고 매매에 쓰지 않는다(fail closed).
 * `outcome`이 아직 없으면 기준 가격의 가장 이른 후보 시각으로 판단한다. 틀려도 놓치는 쪽으로만 틀린다.
 */
class ViewJudgmentSource(
    private val jdbc: JdbcTemplate,
    private val primaryModel: String,
) : JudgmentSource,
    RecentJudgmentSource,
    StoredJudgmentHistory,
    ThresholdSource {
    override fun judgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput> = read(notBefore, asOf)

    /** 뉴스 관문(ADR-0035 3단계). 주 판정자의 판정이면 판단 보류·늦음·소급·매매 가능 여부와 상관없이 표시와 함께 돌려준다. */
    override fun recentJudgments(
        notBefore: Instant,
        asOf: Instant,
    ): List<JudgmentInput> =
        jdbc
            .query(
                """select judgment_id, symbol, market, model_id, verdict, probability, judged_at, published_at, late, backfill,
                          article_backfill, withheld, outcome_actionable
                   from trading_judgment_v
                   where model_id = ? and judged_at >= ? and judged_at <= ? and symbol <> ''
                   order by judged_at, judgment_id""",
                ROW,
                primaryModel,
                Timestamp.from(notBefore),
                Timestamp.from(asOf),
            ).map { it.toInput() }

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

    fun latestJudgedAt(asOf: Instant): Instant? =
        jdbc
            .query(
                "select max(judged_at) from trading_judgment_v where model_id = ? and judged_at <= ?",
                { rs, _ -> rs.getTimestamp(1)?.toInstant() },
                primaryModel,
                Timestamp.from(asOf),
            ).firstOrNull()

    fun latestNasdaqAt(asOf: Instant): Instant? = nasdaqChangePct(asOf)?.observedAt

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
        val articleBackfill: Boolean,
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
            // 소급 기사(운영 시작 전 기사)에 대한 판정도 소급이다.
            backfill = backfill || articleBackfill,
            actionable = outcomeActionable ?: judgedBeforeEarliestReference(),
        )

    private fun Row.judgedBeforeEarliestReference(): Boolean = judgedAt.isBefore(earliestReferenceTime(market, publishedAt))

    companion object {
        const val NASDAQ_INDICATOR = "global:NASDAQ100"
        private val HUNDRED = BigDecimal(100)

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
                    rs.getBoolean("article_backfill"),
                    rs.getObject("withheld")?.let { rs.getBoolean("withheld") },
                    rs.getObject("outcome_actionable")?.let { rs.getBoolean("outcome_actionable") },
                )
            }
    }
}

class ViewWatchlistSource(
    private val jdbc: JdbcTemplate,
) : WatchlistSource {
    override fun watchlist(): List<Instrument> =
        jdbc.query("select symbol, market, name from trading_watchlist_v order by symbol") { rs, _ ->
            Instrument(Symbol(rs.getString("symbol")), Market.valueOf(rs.getString("market")), rs.getString("name"))
        }
}

class ViewIndicatorSource(
    private val jdbc: JdbcTemplate,
) {
    fun latest(indicatorId: String): Quote? =
        jdbc
            .query(
                "select observed_value, observed_at from trading_indicator_v where indicator_id = ? order by observed_at desc limit 1",
                { rs, _ -> Quote(rs.getBigDecimal(1), rs.getTimestamp(2).toInstant()) },
                indicatorId,
            ).firstOrNull()

    fun usdKrw(): Quote? = latest(USD_KRW_INDICATOR)

    companion object {
        const val USD_KRW_INDICATOR = "global:USD_KRW"
    }
}

/** ADR-0018 보강 5. 읽지 못하면 예외를 던지고, 부르는 쪽이 "없음"으로 본다. */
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
                        Symbol.normalize(r.market, r.symbol)?.let { IndexMember(indexId, r.market, it, r.name, r.weight) }
                    }
                IndexMemberSet(indexId, list.first().market, list.minOf { it.refreshedAt }, list.first().asOf, members)
            }
        return IndexMembership(sets)
    }
}

/** ADR-0021 10절. 매수로 읽히는 것은 정확히 `buy`뿐이다. 모르는 방향은 버린다(fail closed). */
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

/** ADR-0021 10절. 모르는 상태는 unknown으로 읽는다(관문에서 `mood_unavailable`). */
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

/**
 * ADR-0037 1절. 엔진은 팀 결정을 계약 뷰 `trading_team_decision_v`로만 읽는다(agent 표를 직접 읽지 않는다).
 * 모르는 행동이나 시장, 읽을 수 없는 종목 코드의 줄은 버린다(fail closed).
 */
class ViewTeamDecisionSource(
    private val jdbc: JdbcTemplate,
) : TeamDecisionSource {
    override fun decisions(asOf: Instant): List<TeamDecisionInput> =
        jdbc
            .query(
                """select decision_id, meeting_id, seq, market, symbol, action, target_weight, stop_price, target_price, holding_days,
                          decided_at, valid_until
                   from trading_team_decision_v
                   where decided_at <= ? and valid_until > ?
                   order by decided_at, decision_id, seq""",
                { rs, _ ->
                    val market = runCatching { Market.valueOf(rs.getString("market")) }.getOrNull()
                    val symbol = market?.let { Symbol.normalize(it, rs.getString("symbol").orEmpty()) }
                    val action =
                        when (rs.getString("action")) {
                            "BUY" -> TeamAction.BUY
                            "SELL" -> TeamAction.SELL
                            "HOLD" -> TeamAction.HOLD
                            else -> null
                        }
                    val weight = rs.getBigDecimal("target_weight")
                    if (market == null || symbol == null || action == null || weight == null) {
                        null
                    } else {
                        TeamDecisionInput(
                            decisionId = rs.getString("decision_id"),
                            meetingId = rs.getString("meeting_id"),
                            seq = rs.getInt("seq"),
                            market = market,
                            symbol = symbol,
                            action = action,
                            targetWeight = weight,
                            stopPrice = rs.getBigDecimal("stop_price"),
                            targetPrice = rs.getBigDecimal("target_price"),
                            holdingDays = rs.getInt("holding_days"),
                            decidedAt = rs.getTimestamp("decided_at").toInstant(),
                            validUntil = rs.getTimestamp("valid_until").toInstant(),
                        )
                    }
                },
                Timestamp.from(asOf),
                Timestamp.from(asOf),
            ).filterNotNull()
}
