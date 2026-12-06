package com.traid.trading.infra.file

import com.traid.trading.command.domain.vo.EntryNewsGate
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.math.BigDecimal
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ADR-0035 3단계. 뉴스 관문(entryNewsGate)은 규칙 파일에서 켜고, 절이 없으면 옛 동작(관문 없음)이다. */
class TradingRulesNewsGateLoaderTest {
    @TempDir lateinit var dir: Path

    private fun file(text: String): String = dir.resolve("rules-${text.hashCode()}.yml").also { Files.writeString(it, text) }.toString()

    private val minimal = "version: v1\nprimaryModel: jev\nopinion:\n  model: \"ollama:qwen3:30b\"\n"

    private fun fails(text: String): String =
        assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(minimal + text)) }.message!!

    @Test
    fun theShippedFileIs20261205Dot2WithTheGateOnAtTheDesignValues() {
        val shipped = TradingRulesLoader.load(null).rules
        assertEquals("2026-12-06.1", shipped.version)
        assertEquals(EntryNewsGate(enabled = true), shipped.entryNewsGate, "24 hours, 0.8 and 0.8 are the design values")
        assertEquals(24, shipped.entryNewsGate.windowHours)
        assertEquals(0, BigDecimal("0.8").compareTo(shipped.entryNewsGate.negativeJudgmentMinProbability))
        assertEquals(0, BigDecimal("0.8").compareTo(shipped.entryNewsGate.opinionSellMinProbability))
        assertEquals("ollama:qwen3:30b", shipped.opinion.model, "the sell opinions come from the fixed opinion model")
        assertEquals("opinion-v3", shipped.opinion.promptVersion)
        assertTrue(shipped.breakout.enabled && shipped.pullback.enabled && shipped.marketTrendGate.enabled, "stage 2 stays as it was")
        assertFalse(shipped.entry.enabled || shipped.opinion.enabled || shipped.moodGate.enabled)
        assertEquals(null, shipped.exit.negativeJudgmentMinProbability, "the news exits stay off")
        assertEquals(null, shipped.exit.opinionSellMinProbability)
    }

    @Test
    fun withoutTheSectionThereIsNoGate() {
        val r = TradingRulesLoader.load(file(minimal)).rules
        assertEquals(EntryNewsGate(), r.entryNewsGate)
        assertFalse(r.entryNewsGate.enabled)
    }

    @Test
    fun theSectionIsReadWithItsDefaults() {
        val on = TradingRulesLoader.load(file(minimal + "entryNewsGate:\n  enabled: true\n")).rules.entryNewsGate
        assertEquals(EntryNewsGate(enabled = true), on)
        val custom =
            TradingRulesLoader
                .load(
                    file(
                        minimal +
                            "entryNewsGate:\n  enabled: true\n  windowHours: 12\n" +
                            "  negativeJudgmentMinProbability: 0.9\n  opinionSellMinProbability: 0.85\n",
                    ),
                ).rules.entryNewsGate
        assertEquals(12, custom.windowHours)
        assertEquals(0, BigDecimal("0.9").compareTo(custom.negativeJudgmentMinProbability))
        assertEquals(0, BigDecimal("0.85").compareTo(custom.opinionSellMinProbability))
    }

    @Test
    fun aBadSectionStopsTheEngine() {
        assertTrue("unknown key" in fails("entryNewsGate:\n  window: 24\n"))
        assertTrue("windowHours" in fails("entryNewsGate:\n  windowHours: 0\n"))
        assertTrue("windowHours" in fails("entryNewsGate:\n  windowHours: 169\n"))
        assertTrue("negativeJudgmentMinProbability" in fails("entryNewsGate:\n  negativeJudgmentMinProbability: 0\n"))
        assertTrue("opinionSellMinProbability" in fails("entryNewsGate:\n  opinionSellMinProbability: 1.5\n"))
        assertTrue("true or false" in fails("entryNewsGate:\n  enabled: yes please\n"))
        val noModel = "version: v1\nprimaryModel: jev\nentryNewsGate:\n  enabled: true\n"
        val message = assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(noModel)) }.message!!
        assertTrue("entryNewsGate.enabled requires opinion.model" in message, message)
    }
}
