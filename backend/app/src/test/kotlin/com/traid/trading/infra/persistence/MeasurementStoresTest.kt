package com.traid.trading.infra.persistence

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.support.DbTest
import com.traid.trading.command.application.BacktestRecord
import com.traid.trading.command.application.BacktestResult
import com.traid.trading.command.application.RollingBacktestRecord
import com.traid.trading.command.application.SignalKindScore
import com.traid.trading.command.application.SignalScoreRecord
import com.traid.trading.command.domain.vo.ChartSignalKind
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.LevelPlan
import com.traid.trading.command.domain.vo.PricePoint
import com.traid.trading.command.domain.vo.RollingBacktestSummary
import com.traid.trading.command.domain.vo.RollingWindow
import com.traid.trading.command.domain.vo.ScoredSignal
import com.traid.trading.command.domain.vo.SignalOutcome
import com.traid.trading.command.domain.vo.SignalScoreSummary
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MeasurementStoresTest : DbTest() {
    @Autowired lateinit var jdbc: JdbcTemplate

    private val t0 = Instant.parse("2026-12-03T01:00:00Z")
    private val from = LocalDate.of(2024, 12, 3)
    private val to = LocalDate.of(2026, 12, 3)

    @BeforeEach
    fun clean() {
        jdbc.update("delete from trading_backtest_result")
    }

    private fun bd(s: String) = BigDecimal(s)

    private fun scoreRecord(at: Instant): SignalScoreRecord {
        val closed =
            SignalOutcome.Closed(
                entryDate = LocalDate.of(2026, 3, 3),
                entryPrice = bd("10000"),
                plan = LevelPlan(bd("10000"), bd("9400"), bd("11000"), bd("9500"), bd("11000"), bd("1.6666666666666667")),
                exitDate = LocalDate.of(2026, 3, 5),
                exitPoint = PricePoint.CLOSE,
                exitPrice = bd("11050"),
                exitRuleId = "exit.level_target",
                heldTradingDays = 2,
                grossReturnPct = bd("10.5"),
                netReturnPct = bd("10.2"),
            )
        val signal =
            ScoredSignal(
                ChartSignalKind.BREAKOUT,
                "breakout:005930:2026-03-02",
                Symbol("005930"),
                Market.KR,
                LocalDate.of(2026, 3, 2),
                closed,
                bd("9.8"),
            )
        val summary = SignalScoreSummary.of(listOf(signal.barDate to signal.excessOverMembersPct), from, to)
        return SignalScoreRecord(
            at,
            "v1",
            from,
            to,
            200,
            listOf(
                SignalKindScore(
                    ChartSignalKind.BREAKOUT,
                    "entry.breakout",
                    summary,
                    4,
                    1,
                    mapOf("not_enough_room" to 1),
                    1,
                    0,
                    1,
                    mapOf("exit.level_target" to 1),
                    listOf(signal),
                    true,
                ),
                SignalKindScore(
                    ChartSignalKind.REBOUND,
                    "entry.rebound",
                    SignalScoreSummary.of(emptyList(), from, to),
                    0,
                    0,
                    emptyMap(),
                    0,
                    0,
                    0,
                    emptyMap(),
                    emptyList(),
                    false,
                ),
            ),
        )
    }

    private fun rollingRecord(at: Instant): RollingBacktestRecord {
        val windows =
            listOf(
                RollingWindow(from, from.plusDays(119), 3, bd("1000"), bd("20000"), bd("0.6667")),
                RollingWindow(from.plusDays(7), from.plusDays(126), 0, bd("0"), bd("0"), null),
            )
        return RollingBacktestRecord(
            at,
            "v1",
            from,
            to,
            listOf("entry.breakout"),
            mapOf("entry.breakout" to ExitPolicy.LEVEL),
            false,
            120,
            5,
            RollingBacktestSummary.of(windows, bd("30000")),
            windows,
        )
    }

    @Test
    fun eachKindRoundTripsAndTheSingleBacktestIgnoresTheMeasurements() {
        val single = JdbcBacktestResultStore(jdbc)
        val scores = JdbcSignalScoreStore(jdbc)
        val rolling = JdbcRollingBacktestStore(jdbc)
        assertNull(scores.latest())
        assertNull(rolling.latest())
        val result =
            BacktestResult(emptyList(), bd("0"), bd("0"), null, 0, emptyList(), emptyList(), emptyMap(), 0, emptyList(), emptyList())
        single.save(BacktestRecord(t0, "v0", from, from.plusDays(30), result, priceOnly = true))
        val score = scoreRecord(t0.plusSeconds(10))
        scores.save(score)
        val roll = rollingRecord(t0.plusSeconds(20))
        rolling.save(roll)

        assertEquals("v0", single.latest()!!.ruleSetVersion, "a newer measurement is not the latest backtest")
        assertEquals(score, scores.latest())
        assertEquals(roll, rolling.latest())
        assertEquals(
            listOf("SINGLE", "SIGNAL_SCORE", "ROLLING"),
            jdbc.queryForList("select kind from trading_backtest_result order by ran_at", String::class.java),
        )
        scores.save(scoreRecord(t0.plusSeconds(30)).copy(ruleSetVersion = "v2"))
        assertEquals("v2", scores.latest()!!.ruleSetVersion)
        assertEquals(roll, rolling.latest())
    }
}
