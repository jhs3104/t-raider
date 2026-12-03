package com.traid.trading.infra.file

import com.traid.trading.command.domain.vo.ExitPolicy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** ADR-0033 2단계: 눌림목 경로와 시장 추세 관문은 규칙 파일에서 읽지만 켤 수는 없다(엔진이 시작하지 않는다). */
class TradingRulesPullbackLoaderTest {
    @TempDir lateinit var dir: Path

    private fun file(text: String): String = dir.resolve("rules-${text.hashCode()}.yml").also { Files.writeString(it, text) }.toString()

    private val minimal = "version: v1\nprimaryModel: jev\n"

    private fun fails(text: String): String =
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + text)) }.message!!

    @Test
    fun theShippedFileLeavesBothOffAndTheDefaultsAreTheDesignValues() {
        val shipped = TradingRulesLoader.load(null).rules
        assertEquals(false, shipped.pullback.enabled)
        assertEquals(false, shipped.marketTrendGate.enabled)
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
    fun theSectionsAreReadButCannotBeSwitchedOnInTheRulesFile() {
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
        assertTrue("pullback.enabled is backtest-only" in fails("pullback:\n  enabled: true\n  exitPolicy: FIXED\n"))
        assertTrue("marketTrendGate.enabled is backtest-only" in fails("marketTrendGate:\n  enabled: true\n"))
    }

    @Test
    fun aBadSectionStopsTheEngine() {
        assertTrue("unknown key" in fails("pullback:\n  minPullback: 2\n"))
        assertTrue("unknown key" in fails("marketTrendGate:\n  sma: 60\n"))
        assertTrue("lookbackBars" in fails("pullback:\n  lookbackBars: 50\n"))
        assertTrue("minPullbackAtr" in fails("pullback:\n  minPullbackAtr: 0\n"))
        assertTrue("smaDays" in fails("marketTrendGate:\n  smaDays: 1\n"))
        assertTrue("more than once" in fails("pullback:\n  id: entry.breakout\n"))
    }
}
