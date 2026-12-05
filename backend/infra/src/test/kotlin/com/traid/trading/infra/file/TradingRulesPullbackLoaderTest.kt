package com.traid.trading.infra.file

import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.MarketTrendGate
import com.traid.trading.command.domain.vo.PullbackRule
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** ADR-0033 2단계에 만든 눌림목 경로와 시장 추세 관문을 ADR-0035 2단계부터 모의 엔진의 규칙 파일에서 켤 수 있다. */
class TradingRulesPullbackLoaderTest {
    @TempDir lateinit var dir: Path

    private fun file(text: String): String = dir.resolve("rules-${text.hashCode()}.yml").also { Files.writeString(it, text) }.toString()

    private val minimal = "version: v1\nprimaryModel: jev\n"

    private fun fails(text: String): String =
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + text)) }.message!!

    @Test
    fun theShippedFileTurnsBothOnWithTheMeasuredValuesAndTheDefaultsAreTheDesignValues() {
        val shipped = TradingRulesLoader.load(null).rules
        assertEquals(true, shipped.pullback.enabled)
        assertEquals(true, shipped.marketTrendGate.enabled)
        assertEquals(false, shipped.rebound.enabled)
        assertEquals(ExitPolicy.LEVEL, shipped.pullback.exitPolicy)
        assertEquals(PullbackRule().copy(enabled = true), shipped.pullback, "the shipped pullback values are the measured defaults")
        assertEquals(MarketTrendGate(enabled = true), shipped.marketTrendGate)
        val r = TradingRulesLoader.load(file(minimal)).rules
        val p = r.pullback
        assertEquals("entry.pullback", p.id)
        assertEquals(60, p.trendSmaDays)
        assertEquals(20, p.pullbackSmaDays)
        assertEquals(5, p.resumeSmaDays)
        assertEquals(20, p.highLookbackBars)
        assertEquals(0, p.minPullbackAtr.compareTo("2.0".toBigDecimal()))
        assertEquals(5, p.touchLookbackBars)
        assertEquals(0, p.touchAtr.compareTo("0.5".toBigDecimal()))
        assertEquals(0, p.minRewardRisk.compareTo("1.5".toBigDecimal()))
        assertEquals(10, p.maxHoldingTradingDays)
        assertEquals(ExitPolicy.LEVEL, p.exitPolicy)
        assertEquals(60, r.marketTrendGate.smaDays)
    }

    @Test
    fun theSectionsAreReadAndMayBeSwitchedOnInTheRulesFile() {
        val r =
            TradingRulesLoader
                .load(
                    file(
                        minimal +
                            "pullback:\n  enabled: false\n  lookbackBars: 100\n  minPullbackAtr: 2.5\n" +
                            "  touchAtr: 0.3\n  exitPolicy: FIXED\n" +
                            "marketTrendGate:\n  enabled: false\n  smaDays: 50\n",
                    ),
                ).rules
        assertEquals(100, r.pullback.lookbackBars)
        assertEquals(0, r.pullback.minPullbackAtr.compareTo("2.5".toBigDecimal()))
        assertEquals(0, r.pullback.touchAtr.compareTo("0.3".toBigDecimal()))
        assertEquals(ExitPolicy.FIXED, r.pullback.exitPolicy)
        assertEquals(50, r.marketTrendGate.smaDays)
        val on =
            TradingRulesLoader
                .load(file(minimal + "pullback:\n  enabled: true\n  exitPolicy: FIXED\nmarketTrendGate:\n  enabled: true\n"))
                .rules
        assertTrue(on.pullback.enabled && on.marketTrendGate.enabled)
    }

    @Test
    fun aBadSectionStopsTheEngine() {
        assertTrue("unknown key" in fails("pullback:\n  minPullback: 2\n"))
        assertTrue("unknown key" in fails("marketTrendGate:\n  sma: 60\n"))
        assertTrue("lookbackBars" in fails("pullback:\n  lookbackBars: 50\n"))
        assertTrue("minPullbackAtr" in fails("pullback:\n  minPullbackAtr: 0\n"))
        assertTrue("smaDays" in fails("marketTrendGate:\n  smaDays: 1\n"))
        assertTrue("smaDays" in fails("marketTrendGate:\n  smaDays: 198\n"), "the index read is one Toss page of 200 bars")
        assertEquals(
            197,
            TradingRulesLoader
                .load(file(minimal + "marketTrendGate:\n  smaDays: 197\n"))
                .rules.marketTrendGate.smaDays,
        )
        assertTrue("more than once" in fails("pullback:\n  id: entry.breakout\n"))
    }
}
