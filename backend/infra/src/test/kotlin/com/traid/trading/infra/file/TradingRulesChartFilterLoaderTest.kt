package com.traid.trading.infra.file

import com.traid.trading.command.domain.vo.ExitPolicy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TradingRulesChartFilterLoaderTest {
    @TempDir lateinit var dir: Path

    private fun file(text: String): String = dir.resolve("rules-${text.hashCode()}.yml").also { Files.writeString(it, text) }.toString()

    private val minimal = "version: v1\nprimaryModel: jev\n"

    private fun fails(text: String): String =
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + text)) }.message!!

    @Test
    fun theShippedFileIsUnchangedAndHasNeitherSection() {
        val loaded = TradingRulesLoader.load(null)
        assertEquals("2026-12-01.2", loaded.version)
        assertEquals(false, loaded.rules.entry.chartFilter.enabled)
        assertEquals(false, loaded.rules.rebound.enabled)
        assertEquals(false, loaded.rules.judgmentNeedsCandles)
        val text =
            TradingRulesLoader::class.java.classLoader
                .getResourceAsStream(TradingRulesLoader.DEFAULT_RESOURCE)!!
                .use { String(it.readAllBytes()) }
        assertTrue("chartFilter" !in text && "rebound" !in text, "the shipped rules file does not mention the new sections")
    }

    @Test
    fun aFileWithoutTheSectionsGetsTheCodeDefaultsWhichAreOff() {
        val r = TradingRulesLoader.load(file(minimal)).rules
        assertEquals(false, r.entry.chartFilter.enabled)
        assertEquals(
            0,
            r.entry.chartFilter.minRoomAtr
                .compareTo("1.0".toBigDecimal()),
        )
        assertEquals(true, r.entry.chartFilter.rejectBelowFallingTrendline)
        assertEquals(false, r.rebound.enabled)
        assertEquals("entry.rebound", r.rebound.id)
        assertEquals(60, r.rebound.lookbackBars)
        assertEquals(ExitPolicy.LEVEL, r.rebound.exitPolicy)
    }

    @Test
    fun theChartFilterSectionIsReadUnderEntry() {
        val r =
            TradingRulesLoader
                .load(
                    file(
                        minimal +
                            "entry:\n  chartFilter:\n    enabled: true\n    minRoomAtr: 1.5\n    rejectBelowFallingTrendline: false\n",
                    ),
                ).rules
        assertEquals(true, r.entry.chartFilter.enabled)
        assertEquals(
            0,
            r.entry.chartFilter.minRoomAtr
                .compareTo("1.5".toBigDecimal()),
        )
        assertEquals(false, r.entry.chartFilter.rejectBelowFallingTrendline)
        assertEquals(ExitPolicy.FIXED, r.entry.exitPolicy)
        assertEquals(true, r.judgmentNeedsCandles)
        assertEquals(false, r.usesLevelExits)
        val onlyEnabled = TradingRulesLoader.load(file(minimal + "entry:\n  chartFilter:\n    enabled: true\n")).rules
        assertEquals(
            0,
            onlyEnabled.entry.chartFilter.minRoomAtr
                .compareTo("1.0".toBigDecimal()),
        )
        assertEquals(true, onlyEnabled.entry.chartFilter.rejectBelowFallingTrendline)
    }

    @Test
    fun aBadChartFilterSectionStopsTheEngine() {
        assertTrue("unknown key" in fails("entry:\n  chartFilter:\n    enabled: true\n    minRoom: 1\n"))
        assertTrue("minRoomAtr" in fails("entry:\n  chartFilter:\n    minRoomAtr: -1\n"))
        assertTrue("minRoomAtr" in fails("entry:\n  chartFilter:\n    minRoomAtr: 11\n"))
        assertTrue("must be a number" in fails("entry:\n  chartFilter:\n    minRoomAtr: lots\n"))
        assertTrue("true or false" in fails("entry:\n  chartFilter:\n    enabled: yes please\n"))
        assertTrue("true or false" in fails("entry:\n  chartFilter:\n    rejectBelowFallingTrendline: 1\n"))
        assertTrue("must be a mapping" in fails("entry:\n  chartFilter: true\n"))
        assertTrue("unknown key" in fails("chartFilter:\n  enabled: true\n"))
    }

    @Test
    fun theReboundSectionIsReadButCannotBeSwitchedOnInTheRulesFile() {
        val r =
            TradingRulesLoader
                .load(
                    file(
                        minimal +
                            "rebound:\n  enabled: false\n  id: entry.rebound\n  lookbackBars: 80\n  minDrawdownAtr: 5\n" +
                            "  minBounceAtr: 1.5\n  smaDays: 10\n  maxHoldingTradingDays: 7\n  exitPolicy: FIXED\n",
                    ),
                ).rules
        assertEquals(false, r.rebound.enabled)
        assertEquals(80, r.rebound.lookbackBars)
        assertEquals(0, r.rebound.minDrawdownAtr.compareTo("5".toBigDecimal()))
        assertEquals(0, r.rebound.minBounceAtr.compareTo("1.5".toBigDecimal()))
        assertEquals(10, r.rebound.smaDays)
        assertEquals(7, r.rebound.maxHoldingTradingDays)
        assertEquals(ExitPolicy.FIXED, r.rebound.exitPolicy)
        val exits = "exits:\n  stopAtr: 0.5\n"
        assertTrue("rebound.enabled is backtest-only" in fails("rebound:\n  enabled: true\n" + exits))
        assertTrue("rebound.enabled is backtest-only" in fails("rebound:\n  enabled: true\n  exitPolicy: FIXED\n"))
    }

    @Test
    fun aBadReboundSectionStopsTheEngine() {
        assertTrue("unknown key" in fails("rebound:\n  minDrawdown: 4\n"))
        assertTrue("lookbackBars" in fails("rebound:\n  lookbackBars: 10\n"))
        assertTrue("minDrawdownAtr" in fails("rebound:\n  minDrawdownAtr: 0\n"))
        assertTrue("minBounceAtr" in fails("rebound:\n  minBounceAtr: -1\n"))
        assertTrue("smaDays" in fails("rebound:\n  smaDays: 1\n"))
        assertTrue("maxHoldingTradingDays" in fails("rebound:\n  maxHoldingTradingDays: 0\n"))
        assertTrue("must be an integer" in fails("rebound:\n  smaDays: 2.5\n"))
        assertTrue("FIXED or LEVEL" in fails("rebound:\n  exitPolicy: TRAIL\n"))
        assertTrue("must not be empty" in fails("rebound:\n  id: \"\"\n"))
        assertTrue("more than once" in fails("rebound:\n  id: entry.breakout\n"))
    }
}
