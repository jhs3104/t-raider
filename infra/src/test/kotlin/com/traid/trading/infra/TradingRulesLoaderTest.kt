package com.traid.trading.infra

import com.traid.trading.command.domain.TradingScope
import com.traid.trading.infra.rules.TradingRulesException
import com.traid.trading.infra.rules.TradingRulesLoader
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TradingRulesLoaderTest {
    @TempDir lateinit var dir: Path

    private fun file(text: String): String = dir.resolve("rules-${text.hashCode()}.yml").also { Files.writeString(it, text) }.toString()

    private val minimal = "version: v1\nprimaryModel: jev\n"

    @Test
    fun theDefaultFileCarriesTheAdr0018Defaults() {
        val loaded = TradingRulesLoader.load(null)
        val r = loaded.rules
        assertEquals(TradingScope.WATCHLIST, r.scope)
        assertEquals(0, r.entry.minProbability.compareTo("0.8".toBigDecimal()))
        assertEquals(20, r.entry.smaDays)
        assertEquals(0, r.exit.stopLossPct.compareTo("-5".toBigDecimal()))
        assertEquals(0, r.exit.takeProfitPct!!.compareTo("10".toBigDecimal()))
        assertEquals(5, r.exit.maxHoldingTradingDays)
        assertEquals(false, r.sizing.nasdaqHalving.enabled)
        assertEquals(0, loaded.limits.dailyLossKrw.compareTo("30000".toBigDecimal()))
        assertEquals(0, loaded.limits.perSymbolMaxKrw.compareTo("500000".toBigDecimal()))
        assertEquals(10, loaded.limits.maxOrdersPerDay)
        assertEquals(5, loaded.limits.maxHoldings)
        assertEquals(64, loaded.hash.length)
        assertTrue(loaded.source.startsWith("classpath:"))
    }

    @Test
    fun anExternalFileOverridesTheDefaultAndChangesTheHash() {
        val base = TradingRulesLoader.load(null)
        val loaded = TradingRulesLoader.load(file("$minimal" + "limits:\n  maxHoldings: 3\n"))
        assertEquals(3, loaded.limits.maxHoldings)
        assertEquals("v1", loaded.version)
        assertNotEquals(base.hash, loaded.hash)
        assertEquals(loaded.hash, TradingRulesLoader.load(file("$minimal" + "limits:\n  maxHoldings: 3\n")).hash)
    }

    @Test
    fun aMissingExternalFileFailsInsteadOfFallingBackToTheDefault() {
        val e = assertFailsWith<TradingRulesException> { TradingRulesLoader.load(dir.resolve("nope.yml").toString()) }
        assertTrue(e.message!!.contains("TRADING_RULES_FILE"))
    }

    @Test
    fun invalidFilesAreRefusedWithAClearMessage() {
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file("not: [valid")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file("- a list")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file("primaryModel: jev\n")) } // version 없음
        assertEquals(
            true,
            assertFailsWith<TradingRulesException> {
                TradingRulesLoader.load(
                    file(minimal + "surprise: 1\n"),
                )
            }.message!!.contains("unknown key"),
        )
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "exit:\n  stopLossPct: 5\n")) } // 손절은 음수
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "exit:\n  takeProfitPct: -1\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "entry:\n  minProbability: abc\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "staleness: soon\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "scope: UNIVERSE\n")) }
    }

    @Test
    fun inconsistentRulesAreRefused() {
        // 매도 지정가가 한도의 가격 범위(2%)를 넘어서 주문마다 거절된다.
        val e = assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "pricing:\n  sellOffsetPct: 3\n")) }
        assertTrue(e.message!!.contains("sellOffsetPct"))
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "sizing:\n  targetAmountKrw: 900000\n")) }
    }

    @Test
    fun theEntryProbabilityMustNotBeBelowThePrimaryModelsWithholdThreshold() {
        val threshold = { model: String -> if (model == "jev") "0.85".toBigDecimal() else null }
        val e = assertFailsWith<TradingRulesException> { TradingRulesLoader.load(null, threshold) } // 기본 0.8 < 0.85
        assertTrue(e.message!!.contains("withhold threshold"))
        assertEquals(
            1,
            TradingRulesLoader
                .load(file(minimal + "entry:\n  minProbability: 0.9\n"), threshold)
                .rules.entry.smaDays
                .coerceAtMost(1),
        )
        // 기준값이 낮으면 통과
        TradingRulesLoader.load(null) { "0.6".toBigDecimal() }
    }
}
