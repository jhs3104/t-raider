package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.vo.BreakoutRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.IndexMemberSet
import com.traid.trading.command.domain.vo.IndexMembership
import com.traid.trading.command.domain.vo.IndicatorReading
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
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
import kotlin.test.assertFailsWith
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
        )
    private val b =
        base.copy(
            entry = base.entry.copy(enabled = false),
            breakout = BreakoutRule(enabled = true),
        )
    private val c =
        base.copy(
            entry = base.entry.copy(enabled = false),
            breakout = BreakoutRule(enabled = true, exitPolicy = ExitPolicy.LEVEL),
        )
    private val d =
        base.copy(
            entry = base.entry.copy(enabled = true, exitPolicy = ExitPolicy.LEVEL),
            breakout = BreakoutRule(enabled = false),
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

    // ---- 백테스트 전용 변형 스위치 (진입 경로, 청산 방식). 운영 규칙은 둘 다 켠 상태로 둔다. ----

    private val live =
        base.copy(
            entry = base.entry.copy(enabled = true, exitPolicy = ExitPolicy.FIXED),
            breakout = BreakoutRule(enabled = true, exitPolicy = ExitPolicy.LEVEL),
        )
    private val judgmentId = live.entry.id
    private val breakoutId = live.breakout.id
    private val fixedExitIds = setOf("exit.stop_loss", "exit.take_profit", "protective.stop_loss")
    private val levelExitIds =
        setOf("exit.level_stop", "exit.trailing_stop", "exit.level_target", "protective.level_stop", "protective.trailing_stop")

    private fun runner(
        rules: RuleSet,
        store: BacktestResultStore = MemoryStore(),
    ) = BacktestRunner(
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

    @Test
    fun `each variant trades only through the listed entry paths and the echo says which`() {
        val r = runner(live)
        val a = r.run(from, to, true, entryPaths = listOf(judgmentId), exitPolicy = "FIXED")
        val b = r.run(from, to, true, entryPaths = listOf(breakoutId), exitPolicy = "FIXED")
        val c = r.run(from, to, true, entryPaths = listOf(breakoutId), exitPolicy = "LEVEL")
        val d = r.run(from, to, true, entryPaths = listOf(judgmentId), exitPolicy = "LEVEL")
        listOf(a, b, c, d).forEach { assertTrue(it.result.tradeCount > 0) }
        assertTrue((a.result.trades + d.result.trades).all { it.entryRuleId == judgmentId })
        assertTrue((b.result.trades + c.result.trades).all { it.entryRuleId == breakoutId })
        assertTrue((a.result.trades + b.result.trades).none { it.exitRuleId in levelExitIds })
        assertTrue((c.result.trades + d.result.trades).none { it.exitRuleId in fixedExitIds })
        assertEquals(listOf(judgmentId), a.entryPaths)
        assertEquals(com.traid.trading.command.domain.vo.ExitPolicy.FIXED, a.exitPolicy)
        assertEquals(listOf(breakoutId), c.entryPaths)
        assertEquals(com.traid.trading.command.domain.vo.ExitPolicy.LEVEL, c.exitPolicy)
        // 둘 다 적으면 두 경로가 모두 켜진다. 적지 않으면 규칙 파일대로다.
        val both = r.run(from, to, true, entryPaths = listOf(judgmentId, breakoutId))
        assertEquals(listOf(judgmentId, breakoutId), both.entryPaths)
        assertEquals(null, both.exitPolicy, "the two paths follow different policies")
        assertEquals(mapOf(judgmentId to ExitPolicy.FIXED, breakoutId to ExitPolicy.LEVEL), both.exitByPath)
        val asConfigured = r.run(from, to, true)
        assertEquals(listOf(judgmentId, breakoutId), asConfigured.entryPaths)
    }

    @Test
    fun `without an override each path keeps its own exit policy in the same run`() {
        val r = runner(live).run(from, to, true)
        assertEquals(null, r.exitPolicy, "mixed policies have no single value")
        assertEquals(mapOf(judgmentId to ExitPolicy.FIXED, breakoutId to ExitPolicy.LEVEL), r.exitByPath)
        val judgmentTrades = r.result.trades.filter { it.entryRuleId == judgmentId }
        val breakoutTrades = r.result.trades.filter { it.entryRuleId == breakoutId }
        // 두 경로가 한 실행에서 함께 사는 장면은 BreakoutCycleTest가 따로 못 박는다. 여기서는 어느 쪽 거래든 자기 경로의 청산만 쓴다.
        assertTrue(judgmentTrades.isNotEmpty() || breakoutTrades.isNotEmpty())
        assertTrue(judgmentTrades.none { it.exitRuleId in levelExitIds }, "judgment-path positions use the fixed exits")
        assertTrue(breakoutTrades.none { it.exitRuleId in fixedExitIds }, "breakout-path positions use the level exits")
    }

    @Test
    fun `the exit policy switch overrides every path for that run only`() {
        val r = runner(live)
        val fixed = r.run(from, to, true, exitPolicy = "FIXED")
        assertEquals(ExitPolicy.FIXED, fixed.exitPolicy)
        assertTrue(fixed.result.trades.none { it.exitRuleId in levelExitIds })
        val level = r.run(from, to, true, exitPolicy = "LEVEL")
        assertEquals(mapOf(judgmentId to ExitPolicy.LEVEL, breakoutId to ExitPolicy.LEVEL), level.exitByPath)
        assertTrue(level.result.trades.none { it.exitRuleId in fixedExitIds })
        assertEquals(ExitPolicy.FIXED, live.entry.exitPolicy)
        assertEquals(ExitPolicy.LEVEL, live.breakout.exitPolicy)
    }

    @Test
    fun `a variant run leaves the live rule set untouched and runs back to back through the service`() {
        val before = live.copy()
        val service = BacktestUseCase({ runner(live) })
        repeat(2) {
            service.run(from, to, true, emptyList(), listOf(judgmentId), "FIXED")
            service.run(from, to, true, emptyList(), listOf(breakoutId), "LEVEL")
        }
        assertEquals(before, live)
        assertEquals(ExitPolicy.FIXED, live.entry.exitPolicy)
        assertEquals(true, live.entry.enabled)
    }

    @Test
    fun `unknown or empty paths, an unknown policy and breakout with explicit symbols are rejected`() {
        val r = runner(live)
        assertFailsWith<BacktestRequestInvalid> { r.run(from, to, true, entryPaths = listOf("entry.nope")) }
        assertFailsWith<BacktestRequestInvalid> { r.run(from, to, true, entryPaths = emptyList()) }
        assertFailsWith<BacktestRequestInvalid> { r.run(from, to, true, exitPolicy = "TRAILING") }
        val e =
            assertFailsWith<BacktestRequestInvalid> {
                r.run(from, to, true, symbols = listOf("000001"), entryPaths = listOf(breakoutId))
            }
        assertTrue(e.message!!.contains("돌파"))
        // 판정 경로만 고르면 종목을 직접 적어도 된다.
        r.run(from, to, true, symbols = listOf("000001"), entryPaths = listOf(judgmentId), exitPolicy = "FIXED")
    }
}
