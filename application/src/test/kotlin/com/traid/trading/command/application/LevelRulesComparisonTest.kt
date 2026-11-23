package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.BreakoutRule
import com.traid.trading.command.domain.IndexMember
import com.traid.trading.command.domain.IndexMemberSet
import com.traid.trading.command.domain.IndexMembership
import com.traid.trading.command.domain.IndicatorReading
import com.traid.trading.command.domain.JudgmentInput
import com.traid.trading.command.domain.LevelExitRules
import com.traid.trading.command.domain.RuleSet
import com.traid.trading.command.domain.TradingLimits
import com.traid.trading.command.domain.TradingScope
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 같은 기간(120일)과 같은 종목(비중 순 30개: 국내 15, 미국 15)에 네 가지 규칙 조합을 가격만으로 되돌려 본다 (ADR-0020 증거).
 * (a) 옛 규칙, (b) 돌파 진입 + 옛 고정 청산, (c) 돌파 진입 + 지지선 청산, (d) 옛 진입 + 지지선 청산.
 *
 * 일봉은 **합성 고정 데이터**다: 시드를 고정한 난수로 만든 구간 전환(횡보, 상승, 하락) 시계열이고 실제 시장 기록이 아니다.
 * 그래서 이 숫자는 규칙이 코드로 돌아가고 서로 다른 경로로 갈리는지 보여 줄 뿐, 규칙의 수익성에 대한 증거가 아니다.
 * 규칙의 기본값은 이 데이터에 맞춰 바꾸지 않았다. 실데이터 비교는 배포 뒤에 실제 일봉으로 따로 돈다.
 */
class LevelRulesComparisonTest {
    private val to = LocalDate.of(2026, 11, 20)
    private val from = to.minusDays(119)
    private val clock: Clock = SteppingClock(Instant.parse("2026-11-21T00:00:00Z"))

    private val krSymbols = (1..15).map { Symbol("%06d".format(it)) }
    private val usSymbols = (1..15).map { Symbol("US" + ('A' + it - 1).toString().repeat(2)) }

    private fun weekdays(
        start: LocalDate,
        end: LocalDate,
    ): List<LocalDate> =
        generateSequence(start) { it.plusDays(1) }
            .takeWhile { !it.isAfter(end) }
            .filter { it.dayOfWeek != DayOfWeek.SATURDAY && it.dayOfWeek != DayOfWeek.SUNDAY }
            .toList()

    /** 구간 전환 시계열. 구간은 25~59일이고 횡보(되돌림), 상승, 하락 중 하나다. 거래량은 큰 움직임에 붙는다. */
    private fun series(
        seed: Long,
        startPrice: Double,
        market: Market,
        dates: List<LocalDate>,
    ): List<DailyBar> {
        val rnd = Random(seed)
        val scale = if (market == Market.KR) 0 else 2
        var price = startPrice
        var left = 0
        var drift = 0.0
        var level = startPrice
        var range = true
        val baseVolume = 200_000.0 + rnd.nextInt(800_000)
        val out = ArrayList<DailyBar>()
        for (d in dates) {
            if (left == 0) {
                when (rnd.nextInt(3)) {
                    0 -> {
                        range = true
                        drift = 0.0
                    }
                    1 -> {
                        range = false
                        drift = 0.004
                    }
                    else -> {
                        range = false
                        drift = -0.003
                    }
                }
                left = 25 + rnd.nextInt(35)
                level = price
            }
            left--
            val vol = if (range) 0.010 else 0.016
            val pull = if (range) 0.15 * (level - price) / price else 0.0
            val ret = drift + pull + vol * rnd.nextGaussian()
            val open = price * (1 + 0.002 * rnd.nextGaussian())
            val close = price * (1 + ret)
            val high = maxOf(open, close) * (1 + 0.004 * Math.abs(rnd.nextGaussian()))
            val low = minOf(open, close) * (1 - 0.004 * Math.abs(rnd.nextGaussian()))
            val volume = baseVolume * (1 + 6 * Math.abs(ret) / 0.016) * (0.7 + 0.6 * rnd.nextDouble())

            fun p(v: Double) = BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP)
            out += DailyBar(d, p(open), p(close), p(high), p(low), BigDecimal.valueOf(volume).setScale(0, RoundingMode.HALF_UP))
            price = close
        }
        return out
    }

    private val dates = weekdays(from.minusDays(160), to)

    private val data: Map<Symbol, List<DailyBar>> =
        krSymbols.mapIndexed { i, s -> s to series(100L + i, 8_000.0 + i * 3_500.0, Market.KR, dates) }.toMap() +
            usSymbols.mapIndexed { i, s -> s to series(500L + i, 15.0 + i * 7.0, Market.US, dates) }.toMap()

    private val membership =
        IndexMembership(
            listOf(
                IndexMemberSet(
                    "KOSPI200",
                    Market.KR,
                    clock.instant().minus(Duration.ofDays(1)),
                    null,
                    krSymbols.mapIndexed { i, s -> IndexMember("KOSPI200", Market.KR, s, "kr${s.value}", 30.0 - i) },
                ),
                IndexMemberSet(
                    "SP500",
                    Market.US,
                    clock.instant().minus(Duration.ofDays(1)),
                    null,
                    usSymbols.mapIndexed { i, s -> IndexMember("SP500", Market.US, s, "us${s.value}", 7.0 - i * 0.3) },
                ),
            ),
        )

    private class MemoryStore : BacktestResultStore {
        var last: BacktestRecord? = null

        override fun save(record: BacktestRecord) {
            last = record
        }

        override fun latest(): BacktestRecord? = last
    }

    private val noHistory =
        object : StoredJudgmentHistory {
            override fun judgments(
                from: Instant,
                to: Instant,
            ): List<JudgmentInput> = emptyList()

            override fun nasdaqReadings(
                from: Instant,
                to: Instant,
            ): List<IndicatorReading> = emptyList()
        }

    private val base =
        RuleSet(
            version = "fixture",
            primaryModel = "jev",
            scope = TradingScope.INDEX_MEMBERS,
            entry = RuleSet(version = "x", primaryModel = "x").entry,
        )

    private fun run(rules: RuleSet): BacktestResult {
        val store = MemoryStore()
        val runner =
            BacktestRunner(
                rules,
                TradingLimits(),
                { emptyList() },
                { symbol, _, f, t -> data.getValue(symbol).filter { !it.date.isBefore(f) && !it.date.isAfter(t) } },
                noHistory,
                store,
                { BigDecimal("1400") },
                clock,
                { membership },
            )
        return runner.run(from, to, priceOnly = true).result
    }

    private val a =
        base.copy(
            entry = base.entry.copy(enabled = true),
            breakout = BreakoutRule(enabled = false),
            levelExits = LevelExitRules(enabled = false),
        )
    private val b =
        base.copy(
            entry = base.entry.copy(enabled = false),
            breakout = BreakoutRule(enabled = true),
            levelExits = LevelExitRules(enabled = false),
        )
    private val c =
        base.copy(
            entry = base.entry.copy(enabled = false),
            breakout = BreakoutRule(enabled = true),
            levelExits = LevelExitRules(enabled = true),
        )
    private val d =
        base.copy(
            entry = base.entry.copy(enabled = true),
            breakout = BreakoutRule(enabled = false),
            levelExits = LevelExitRules(enabled = true),
        )

    private fun row(
        name: String,
        r: BacktestResult,
    ): String {
        val win =
            r.winRate
                ?.multiply(BigDecimal(100))
                ?.setScale(1, RoundingMode.HALF_UP)
                ?.toPlainString() ?: "-"
        val entries = r.byEntryRule.joinToString(",") { "${it.ruleId}:${it.trades}" }
        val exits = r.byExitRule.joinToString(",") { "${it.ruleId}:${it.trades}/${it.netPnlKrw.setScale(0, RoundingMode.HALF_UP)}" }
        return "| $name | ${r.tradeCount} | $win | ${r.netPnlKrw.setScale(0, RoundingMode.HALF_UP).toPlainString()} | " +
            "${r.maxDrawdownKrw.setScale(0, RoundingMode.HALF_UP).toPlainString()} | $entries | $exits |"
    }

    @Test
    fun `four rule combinations run through the same code and are deterministic`() {
        val ra = run(a)
        val rb = run(b)
        val rc = run(c)
        val rd = run(d)
        println("FIXTURE-TABLE | variant | trades | win% | net KRW | max drawdown KRW | entries | exits (trades/net KRW) |")
        println("FIXTURE-TABLE " + row("(a) old rule", ra))
        println("FIXTURE-TABLE " + row("(b) breakout + fixed exits", rb))
        println("FIXTURE-TABLE " + row("(c) breakout + level exits", rc))
        println("FIXTURE-TABLE " + row("(d) old entry + level exits", rd))

        // 같은 입력이면 같은 결과다.
        assertEquals(rc.trades, run(c).trades)
        // 경로별 규칙 ID가 거래 기록에 남아서 경로마다 따로 잴 수 있다.
        assertTrue(ra.trades.all { it.entryRuleId == "entry.judgment_sma" })
        assertTrue(rd.trades.all { it.entryRuleId == "entry.judgment_sma" })
        assertTrue(rb.trades.all { it.entryRuleId == "entry.breakout" })
        assertTrue(rc.trades.all { it.entryRuleId == "entry.breakout" })
        // 옛 고정 청산은 지지선 청산 ID를 쓰지 않고, 지지선 청산은 고정 손절·익절 ID를 쓰지 않는다.
        val fixedExitIds = setOf("exit.stop_loss", "exit.take_profit", "protective.stop_loss")
        val levelExitIds =
            setOf("exit.level_stop", "exit.trailing_stop", "exit.level_target", "protective.level_stop", "protective.trailing_stop")
        assertTrue((ra.trades + rb.trades).none { it.exitRuleId in levelExitIds })
        assertTrue((rc.trades + rd.trades).none { it.exitRuleId in fixedExitIds })
        // 모든 변형이 실제로 거래를 했다(표가 비어 있으면 비교가 아니다).
        listOf(ra, rb, rc, rd).forEach { assertTrue(it.tradeCount > 0) }
    }
}
