package com.traid.trading.infra.file

import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.TradingScope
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
        assertEquals(TradingScope.INDEX_MEMBERS, r.scope)
        assertEquals(10, r.selection.maxCandidates)
        assertEquals(java.time.Duration.ofDays(14), r.selection.membershipMaxAge)
        assertEquals(200, r.selection.backtestMembers)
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
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file("primaryModel: jev\n")) }
        assertEquals(
            true,
            assertFailsWith<TradingRulesException> {
                TradingRulesLoader.load(
                    file(minimal + "surprise: 1\n"),
                )
            }.message!!.contains("unknown key"),
        )
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "exit:\n  stopLossPct: 5\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "exit:\n  takeProfitPct: -1\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "entry:\n  minProbability: abc\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "staleness: soon\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "scope: UNIVERSE\n")) }
    }

    @Test
    fun scopeDefaultsToIndexMembersAndWatchlistStaysAllowed() {
        assertEquals(TradingScope.INDEX_MEMBERS, TradingRulesLoader.load(file(minimal)).rules.scope)
        assertEquals(TradingScope.WATCHLIST, TradingRulesLoader.load(file(minimal + "scope: WATCHLIST\n")).rules.scope)
        assertEquals(TradingScope.INDEX_MEMBERS, TradingRulesLoader.load(file(minimal + "scope: INDEX_MEMBERS\n")).rules.scope)
    }

    @Test
    fun anUnknownOrMisspelledScopeFailsClosed() {
        for (bad in listOf("ALL", "index_members", "NASDAQ100", "\"\"", "[WATCHLIST]", "1")) {
            assertFailsWith<TradingRulesException>("scope: $bad") { TradingRulesLoader.load(file(minimal + "scope: $bad\n")) }
        }
    }

    @Test
    fun theSelectionOptionsAreReadAndValidated() {
        val r =
            TradingRulesLoader
                .load(file(minimal + "selection:\n  maxCandidates: 3\n  membershipMaxAge: P7D\n  backtestMembers: 12\n"))
                .rules.selection
        assertEquals(3, r.maxCandidates)
        assertEquals(java.time.Duration.ofDays(7), r.membershipMaxAge)
        assertEquals(12, r.backtestMembers)
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "selection:\n  maxCandidates: 0\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "selection:\n  backtestMembers: 201\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "selection:\n  membershipMaxAge: soon\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "selection:\n  surprise: 1\n")) }
    }

    @Test
    fun inconsistentRulesAreRefused() {
        val e = assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "pricing:\n  sellOffsetPct: 3\n")) }
        assertTrue(e.message!!.contains("sellOffsetPct"))
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "sizing:\n  targetAmountKrw: 900000\n")) }
    }

    @Test
    fun theDefaultFileCarriesTheBreakoutAndLevelExitDefaults() {
        val r = TradingRulesLoader.load(null).rules
        assertEquals(false, r.entry.enabled)
        assertTrue(r.breakout.enabled)
        assertEquals("entry.breakout", r.breakout.id)
        assertEquals(2, r.breakout.minTouches)
        assertEquals(0, r.breakout.breakoutAtr.compareTo("0.2".toBigDecimal()))
        assertEquals(0, r.breakout.minVolumeRatio.compareTo("1.5".toBigDecimal()))
        assertEquals(0, r.breakout.minRewardRisk.compareTo("1.5".toBigDecimal()))
        assertEquals(10, r.breakout.maxHoldingTradingDays)
        assertEquals(100, r.breakout.scanMaxPerMarket)
        assertEquals(10, r.breakout.scanBatchPerCycle)
        assertEquals(ExitPolicy.FIXED, r.entry.exitPolicy)
        assertEquals(ExitPolicy.LEVEL, r.breakout.exitPolicy)
        assertEquals(0, r.levelExits.stopAtr.compareTo("0.5".toBigDecimal()))
        assertEquals(0, r.levelExits.minStopPct.compareTo("2".toBigDecimal()))
        assertEquals(0, r.levelExits.maxStopPct.compareTo("8".toBigDecimal()))
        assertEquals(0, r.levelExits.fallbackStopPct.compareTo("5".toBigDecimal()))
        assertEquals(0, r.levelExits.fallbackTargetPct.compareTo("10".toBigDecimal()))
        assertEquals(0, r.levelExits.trailStartAtr.compareTo("1".toBigDecimal()))
        assertEquals(0, r.levelExits.trailAtr.compareTo("2".toBigDecimal()))
        assertEquals(0, r.levelExits.riskBudgetKrw.compareTo("15000".toBigDecimal()))
        assertEquals(null, r.exit.negativeJudgmentMinProbability)
        assertEquals("2026-12-06.1", r.version)
    }

    @Test
    fun theNegativeJudgmentExitIsOffOnlyWhenTheFileSaysNull() {
        assertEquals(
            0,
            TradingRulesLoader
                .load(file(minimal))
                .rules.exit.negativeJudgmentMinProbability!!
                .compareTo("0.8".toBigDecimal()),
        )
        val off = TradingRulesLoader.load(file(minimal + "exit:\n  negativeJudgmentMinProbability: null\n")).rules
        assertEquals(null, off.exit.negativeJudgmentMinProbability)
    }

    @Test
    fun aFileWithoutTheNewSectionsKeepsTheOldBehaviorAndTheNewPathsAreOff() {
        val r = TradingRulesLoader.load(file(minimal)).rules
        assertTrue(r.entry.enabled)
        assertEquals(false, r.breakout.enabled)
        assertEquals(ExitPolicy.FIXED, r.entry.exitPolicy)
        assertEquals(ExitPolicy.FIXED, r.breakout.exitPolicy)
        assertEquals(false, r.usesLevelExits)
    }

    @Test
    fun eachPathAndItsPolicyAreSetSeparately() {
        val off =
            TradingRulesLoader
                .load(
                    file(minimal + "entry:\n  enabled: false\n  exitPolicy: FIXED\nbreakout:\n  enabled: false\n  exitPolicy: FIXED\n"),
                ).rules
        assertEquals(false, off.entry.enabled)
        assertEquals(false, off.breakout.enabled)
        assertEquals(false, off.usesLevelExits)
        val mixed =
            TradingRulesLoader
                .load(
                    file(
                        minimal +
                            "entry:\n  exitPolicy: FIXED\nbreakout:\n  enabled: true\n  exitPolicy: LEVEL\nexits:\n  riskBudgetKrw: 12000\n",
                    ),
                ).rules
        assertEquals(ExitPolicy.FIXED, mixed.entry.exitPolicy)
        assertEquals(ExitPolicy.LEVEL, mixed.breakout.exitPolicy)
        assertEquals(0, mixed.levelExits.riskBudgetKrw.compareTo("12000".toBigDecimal()))
    }

    @Test
    fun theOldExitsEnabledShapeStillLoadsAndMapsToTheSamePolicyForBothPaths() {
        val on =
            TradingRulesLoader
                .load(
                    file(minimal + "breakout:\n  enabled: true\nexits:\n  enabled: true\n  riskBudgetKrw: 9000\n"),
                ).rules
        assertEquals(ExitPolicy.LEVEL, on.entry.exitPolicy)
        assertEquals(ExitPolicy.LEVEL, on.breakout.exitPolicy)
        assertEquals(0, on.levelExits.riskBudgetKrw.compareTo("9000".toBigDecimal()))
        val off = TradingRulesLoader.load(file(minimal + "breakout:\n  enabled: true\nexits:\n  enabled: false\n")).rules
        assertEquals(ExitPolicy.FIXED, off.entry.exitPolicy)
        assertEquals(ExitPolicy.FIXED, off.breakout.exitPolicy)
        val both =
            TradingRulesLoader
                .load(
                    file(minimal + "breakout:\n  enabled: true\n  exitPolicy: FIXED\nexits:\n  enabled: true\n"),
                ).rules
        assertEquals(ExitPolicy.LEVEL, both.entry.exitPolicy)
        assertEquals(ExitPolicy.FIXED, both.breakout.exitPolicy)
    }

    @Test
    fun aFileThatOmitsTheScanKeysKeepsTheCodeDefaultsAndTheOldShapeRaisesAStatusAlert() {
        val omitted = TradingRulesLoader.load(file(minimal + "breakout:\n  enabled: true\n"))
        assertEquals(30, omitted.rules.breakout.scanMaxPerMarket)
        assertEquals(30, omitted.rules.selection.backtestMembers)
        assertEquals(emptyList(), omitted.alerts)
        assertEquals(emptyList(), TradingRulesLoader.load(null).alerts)
        val old = TradingRulesLoader.load(file(minimal + "breakout:\n  enabled: true\nexits:\n  enabled: true\n"))
        assertEquals(1, old.alerts.size)
        assertTrue("판정 경로도 지지선 손절" in old.alerts.single())
        val oldOff = TradingRulesLoader.load(file(minimal + "exits:\n  enabled: false\n"))
        assertTrue("고정 손절" in oldOff.alerts.single())
    }

    @Test
    fun anUnknownPolicyAndALevelPolicyWithoutAnExitsSectionFailClosed() {
        for (
        text in
        listOf(
            "entry:\n  exitPolicy: TRAILING\n",
            "breakout:\n  exitPolicy: level\n",
            "breakout:\n  exitPolicy: \"\"\n",
            "breakout:\n  exitPolicy: 5\n",
            "breakout:\n  exitPolicy: LEVEL\n",
            "entry:\n  exitPolicy: LEVEL\n",
            "breakout:\n  exitPolicy: LEVEL\nexits:\n  trailAtr: 0\n",
            "entry:\n  exitPolicy: LEVEL\nexits:\n  riskBudgetKrw: 40000\n",
        )
        ) {
            assertFailsWith<TradingRulesException>(text) { TradingRulesLoader.load(file(minimal + text)) }
        }
    }

    @Test
    fun theNewSectionsFailClosedOnUnknownKeysBadTypesAndOutOfRangeValues() {
        val bad =
            listOf(
                "breakout:\n  surprise: 1\n",
                "exits:\n  surprise: 1\n",
                "breakout:\n  enabled: yes please\n",
                "breakout:\n  minTouches: 0\n",
                "breakout:\n  minTouches: 2.5\n",
                "breakout:\n  breakoutAtr: -0.1\n",
                "breakout:\n  minVolumeRatio: 0.5\n",
                "breakout:\n  minRewardRisk: 0\n",
                "breakout:\n  lookbackBars: 10\n",
                "breakout:\n  smaDays: 90\n  lookbackBars: 90\n",
                "breakout:\n  scanMaxPerMarket: 0\n",
                "breakout:\n  scanMaxPerMarket: 101\n",
                "breakout:\n  maxHoldingTradingDays: abc\n",
                "exits:\n  trailAtr: 0\n",
                "exits:\n  riskBudgetKrw: -1\n",
                "exits:\n  maxStopPct: 40\n",
                "entry:\n  enabled: 1\n",
                "breakout: [1, 2]\n",
            )
        for (text in bad) {
            assertFailsWith<TradingRulesException>(text) { TradingRulesLoader.load(file(minimal + text)) }
        }
    }

    @Test
    fun inconsistentCombinationsAreRefused() {
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "exits:\n  minStopPct: 8\n  maxStopPct: 8\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "exits:\n  minStopPct: 9\n  maxStopPct: 8\n")) }
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + "exits:\n  fallbackStopPct: 9\n")) }
        val e =
            assertFailsWith<TradingRulesException> {
                TradingRulesLoader.load(file(minimal + "breakout:\n  exitPolicy: LEVEL\nexits:\n  riskBudgetKrw: 40000\n"))
            }
        assertTrue(e.message!!.contains("riskBudgetKrw"))
        val w =
            assertFailsWith<TradingRulesException> {
                TradingRulesLoader.load(
                    file(
                        minimal + "scope: WATCHLIST\nbreakout:\n  enabled: true\n",
                    ),
                )
            }
        assertTrue(w.message!!.contains("breakout"))
        assertEquals(
            TradingScope.WATCHLIST,
            TradingRulesLoader.load(file(minimal + "scope: WATCHLIST\nbreakout:\n  enabled: false\n")).rules.scope,
        )
    }
}
