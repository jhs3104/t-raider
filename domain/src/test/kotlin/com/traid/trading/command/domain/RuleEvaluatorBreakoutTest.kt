package com.traid.trading.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 돌파 경로(B), 두 경로의 우선순위, 지지선 청산 정책, 옛 보유 종목의 정책을 규칙 평가기 수준에서 시험한다. */
class RuleEvaluatorBreakoutTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z") // 목 10:00 KST
    private val sym = Symbol("005930")
    private val other = Symbol("000660")

    private fun bd(s: String) = BigDecimal(s)

    private val base = RuleSet(version = "v2", primaryModel = "jev", breakout = BreakoutRule(enabled = true))
    private val withLevels = base.copy(levelExits = LevelExitRules(enabled = true))

    private fun closes(): List<DailyClose> {
        val days = generateSequence(LocalDate.of(2026, 11, 18)) { it.minusDays(1) }.take(20).toList().reversed()
        return days.mapIndexed { i, d -> DailyClose(d, if (i == 19) bd("105") else bd("100")) }
    }

    private fun snap(
        symbol: Symbol,
        last: String,
        lastAt: Instant = now.minusSeconds(10),
        candles: List<DailyCandle> = emptyList(),
    ) = SymbolSnapshot(symbol, Market.KR, bd(last), lastAt, closes(), candles)

    private fun market(
        vararg snaps: SymbolSnapshot,
        breakouts: Set<Symbol> = emptySet(),
    ) = MarketSnapshot(now, snaps.associateBy { it.symbol }, snaps.map { it.symbol }.toSet(), bd("1400"), breakouts)

    /** 종가 100 근처에서 지지선 95, 저항선 없음. 종가 100을 돌파한 신호. */
    private fun signal(
        symbol: Symbol = sym,
        volumeRatio: Double = 2.5,
        levels: List<Double> = listOf(95.0),
    ) = BreakoutSignal(
        symbol,
        Market.KR,
        "삼성전자",
        LocalDate.of(2026, 11, 18),
        BreakoutKind.RESISTANCE,
        levelPrice = 98.0,
        touches = 3,
        close = 100.0,
        atr = 2.0,
        volumeRatio = volumeRatio,
        sma = 96.0,
        levels = levels,
    )

    private fun judgment(symbol: Symbol = other) =
        JudgmentInput(
            "j-${symbol.value}",
            symbol,
            Market.KR,
            JudgmentDirection.POSITIVE,
            bd("0.9"),
            "jev",
            now.minusSeconds(300),
            false,
            false,
            false,
            true,
        )

    private fun eval(
        rules: RuleSet,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio = Portfolio(),
    ) = RuleEvaluator.evaluateDetailed(rules, snapshot, inputs, portfolio, now)

    // 진입

    @Test
    fun `a breakout signal becomes an entry that records the path and its inputs`() {
        val snapshot = market(snap(sym, "100"), breakouts = setOf(sym))
        val i = eval(base, snapshot, RuleInputs(emptyList(), breakouts = listOf(signal()))).intents.single()
        assertEquals("entry.breakout", i.ruleId)
        assertEquals(OrderKind.ENTRY, i.kind)
        val v = i.snapshot.values
        assertEquals("breakout", v["path"])
        assertEquals("RESISTANCE", v["breakoutKind"])
        assertEquals("98.0000", v["levelPrice"])
        assertEquals("3", v["touches"])
        assertEquals("2.0000", v["atr"])
        assertEquals("2.5000", v["volumeRatio"])
        assertEquals("breakout:005930:2026-11-18", v["signalId"])
        // 지지선 95 - 0.5 x 2 = 94는 진입가 100의 -6%라서 -2%~-8% 안이다. 목표는 저항선이 없어 +10%.
        assertEquals("94", v["levelStop"])
        assertEquals("110", v["levelTarget"])
        assertEquals(emptyList(), i.snapshot.judgmentIds)
    }

    @Test
    fun `with the old exits the breakout position stays fixed but remembers its holding days`() {
        val snapshot = market(snap(sym, "100"), breakouts = setOf(sym))
        val i = eval(base, snapshot, RuleInputs(emptyList(), breakouts = listOf(signal()))).intents.single()
        assertEquals("FIXED", i.snapshot.values["exitPolicy"])
        assertEquals("10", i.snapshot.values["maxHoldingTradingDays"])
        assertTrue(i.snapshot.values["stopPrice"] == null)
        // 수량은 옛 크기(목표 금액 300,000원 / 100원).
        assertEquals(3000, i.quantity)
    }

    @Test
    fun `with level exits the stop target and atr are recorded and the quantity follows the risk budget`() {
        val snapshot = market(snap(sym, "100"), breakouts = setOf(sym))
        val i = eval(withLevels, snapshot, RuleInputs(emptyList(), breakouts = listOf(signal()))).intents.single()
        val v = i.snapshot.values
        assertEquals("LEVEL", v["exitPolicy"])
        assertEquals("94", v["stopPrice"])
        assertEquals("110", v["targetPrice"])
        assertEquals("2.0000", v["atr"])
        // 위험 6원 -> 6000 / 6 = 1000주, 종목당 한도 500000 / 100 = 5000주 -> 1000주.
        assertEquals(1000, i.quantity)
    }

    @Test
    fun `the room filter is applied again with the price at order time`() {
        // 신호 때 종가는 100이었지만 지금은 108이다. 위에 저항선 110이 있으면 108에서는 자리가 모자란다.
        val crowded = signal(levels = listOf(95.0, 110.0))
        val snapshot = market(snap(sym, "108"), breakouts = setOf(sym))
        val r = eval(base, snapshot, RuleInputs(emptyList(), breakouts = listOf(crowded)))
        assertTrue(r.intents.isEmpty())
        assertEquals(1, r.breakoutRejections[Rejection.NO_ROOM])
    }

    @Test
    fun `both paths feed the same list with judgments first then breakouts by volume ratio`() {
        val third = Symbol("035420")
        val snapshot =
            MarketSnapshot(
                now,
                listOf(sym, other, third).associateWith { snap(it, "100") },
                setOf(sym, other, third),
                bd("1400"),
                setOf(sym, third),
            )
        val inputs =
            RuleInputs(
                listOf(judgment(other)),
                breakouts = listOf(signal(sym, volumeRatio = 2.0), signal(third, volumeRatio = 4.0)),
            )
        val intents = eval(base, snapshot, inputs).intents
        assertEquals(listOf("entry.judgment_sma", "entry.breakout", "entry.breakout"), intents.map { it.ruleId })
        assertEquals(listOf(other, third, sym), intents.map { it.symbol })
    }

    @Test
    fun `a symbol the judgment path took is not bought twice by the breakout path`() {
        val snapshot =
            MarketSnapshot(now, mapOf(sym to snap(sym, "100")), setOf(sym), bd("1400"), emptySet())
        val inputs = RuleInputs(listOf(judgment(sym)), breakouts = listOf(signal(sym)))
        val r = eval(base, snapshot, inputs)
        assertEquals(listOf("entry.judgment_sma"), r.intents.map { it.ruleId })
        assertEquals(1, r.breakoutRejections[Rejection.TAKEN_BY_OTHER_PATH])
    }

    @Test
    fun `each path can be switched off`() {
        val snapshot = market(snap(sym, "100"), snap(other, "100"), breakouts = setOf(sym))
        val inputs = RuleInputs(listOf(judgment(other)), breakouts = listOf(signal(sym)))
        val noBreakout = eval(base.copy(breakout = BreakoutRule(enabled = false)), snapshot, inputs).intents
        assertEquals(listOf("entry.judgment_sma"), noBreakout.map { it.ruleId })
        val noJudgment = eval(base.copy(entry = base.entry.copy(enabled = false)), snapshot, inputs).intents
        assertEquals(listOf("entry.breakout"), noJudgment.map { it.ruleId })
    }

    @Test
    fun `the same signal is not used twice`() {
        val snapshot = market(snap(sym, "100"), breakouts = setOf(sym))
        val used = Portfolio(usedJudgmentIds = setOf("breakout:005930:2026-11-18"))
        val r = eval(base, snapshot, RuleInputs(emptyList(), breakouts = listOf(signal())), used)
        assertTrue(r.intents.isEmpty())
        assertEquals(1, r.breakoutRejections[Rejection.JUDGMENT_USED])
    }

    @Test
    fun `a judgment entry with level exits plans from its own daily candles and rejects without them`() {
        val rules = base.copy(levelExits = LevelExitRules(enabled = true), breakout = BreakoutRule(enabled = false))
        val none = eval(rules, market(snap(other, "105")), RuleInputs(listOf(judgment(other))))
        assertTrue(none.intents.isEmpty())
        assertEquals(1, none.entryRejections[Rejection.NO_LEVEL_DATA])

        val flat =
            (0 until 30).map {
                DailyCandle(LocalDate.of(2026, 10, 1).plusDays(it.toLong()), bd("100"), bd("101"), bd("99"), bd("100"), bd("1000"))
            }
        val ok = eval(rules, market(snap(other, "105", candles = flat)), RuleInputs(listOf(judgment(other))))
        val i = ok.intents.single()
        assertEquals("entry.judgment_sma", i.ruleId)
        assertEquals("LEVEL", i.snapshot.values["exitPolicy"])
        assertEquals("judgment", i.snapshot.values["path"])
    }

    // 청산

    private fun open(
        policy: ExitPolicy,
        stop: String? = null,
        target: String? = null,
        trailing: Boolean = false,
        holding: Int? = null,
        openedAt: Instant = Instant.parse("2026-11-17T01:00:00Z"),
    ) = Position(
        sym,
        Market.KR,
        3,
        bd("100"),
        BigDecimal.ZERO,
        openedAt,
        "entry.breakout",
        OrderId("e1"),
        exitPolicy = policy,
        stopPrice = stop?.let(::bd),
        targetPrice = target?.let(::bd),
        entryAtr = stop?.let { bd("2") },
        highestClose = bd("100"),
        trailing = trailing,
        maxHoldingTradingDays = holding,
    )

    private fun exitsFor(
        position: Position,
        last: String,
        rules: RuleSet = withLevels,
    ) = eval(rules, market(snap(sym, last)), RuleInputs(emptyList()), Portfolio(positions = listOf(position))).intents

    @Test
    fun `an old position keeps the fixed stop even when level exits are on`() {
        // 옛 종목(FIXED): 94.9는 -5.1%라서 옛 손절이 발동한다. 새 규칙이 켜져 있어도 다시 계획하지 않는다.
        val fixed = exitsFor(open(ExitPolicy.FIXED), "94.9").single()
        assertEquals("exit.stop_loss", fixed.ruleId)
        // 옛 종목은 +10% 익절도 그대로다.
        assertEquals("exit.take_profit", exitsFor(open(ExitPolicy.FIXED), "110").single().ruleId)
        // 새 종목(LEVEL, 손절 90)은 같은 가격에서 아무것도 하지 않는다.
        assertTrue(exitsFor(open(ExitPolicy.LEVEL, stop = "90", target = "120"), "94.9").isEmpty())
    }

    @Test
    fun `a level position exits at its own stop target and trailing stop with distinct rule ids`() {
        assertEquals("exit.level_stop", exitsFor(open(ExitPolicy.LEVEL, stop = "94", target = "120"), "93.9").single().ruleId)
        assertEquals(
            "exit.trailing_stop",
            exitsFor(open(ExitPolicy.LEVEL, stop = "104", target = "120", trailing = true), "103.9").single().ruleId,
        )
        assertEquals("exit.level_target", exitsFor(open(ExitPolicy.LEVEL, stop = "94", target = "112"), "112").single().ruleId)
        // 고정 익절 +10%는 새 종목에 적용되지 않는다.
        assertTrue(exitsFor(open(ExitPolicy.LEVEL, stop = "94", target = "120"), "111").isEmpty())
    }

    @Test
    fun `max holding days is per position`() {
        // 11/17 진입, 오늘 11/19: 보유 2거래일째. 경로별 최대 보유일을 따른다.
        val rules = withLevels.copy(exit = withLevels.exit.copy(maxHoldingTradingDays = 2))
        assertEquals("exit.max_holding", exitsFor(open(ExitPolicy.FIXED), "101", rules).single().ruleId)
        assertTrue(exitsFor(open(ExitPolicy.FIXED, holding = 10), "101", rules).isEmpty())
        assertEquals(
            "exit.max_holding",
            exitsFor(open(ExitPolicy.LEVEL, stop = "90", target = "120", holding = 2), "101", rules).single().ruleId,
        )
    }

    @Test
    fun `the protective order price comes from the position and its record says whether it trails`() {
        val level = open(ExitPolicy.LEVEL, stop = "97", target = "120", trailing = true)
        val order = RuleEvaluator.protectiveOrder(withLevels, level, bd("101"), bd("1400"), now)
        assertEquals(bd("97"), order.limitPrice)
        assertEquals("true", order.snapshot.values["trailing"])
        assertEquals("protective.trailing_stop", order.ruleId)
        assertEquals("LEVEL", order.snapshot.values["exitPolicy"])
        val old = RuleEvaluator.protectiveOrder(withLevels, open(ExitPolicy.FIXED), bd("101"), bd("1400"), now)
        assertEquals(bd("95"), old.limitPrice)
        assertNull(old.snapshot.values["exitPolicy"])
        assertEquals("protective.stop_loss", old.ruleId)
        assertEquals(
            "protective.level_stop",
            RuleEvaluator.protectiveOrder(withLevels, open(ExitPolicy.LEVEL, stop = "97"), bd("101"), bd("1400"), now).ruleId,
        )
    }
}
