package com.traid.trading.infra

import com.traid.trading.command.domain.ExitPolicy
import com.traid.trading.infra.rules.TradingRulesException
import com.traid.trading.infra.rules.TradingRulesLoader
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 규칙 절 `opinion`, `moodGate` (ADR-0021 10절). 설정 검증은 fail closed: 엔진은 시작하지 않는다. */
class TradingRulesOpinionLoaderTest {
    @TempDir lateinit var dir: Path

    private fun file(text: String): String = dir.resolve("rules-${text.hashCode()}.yml").also { Files.writeString(it, text) }.toString()

    private val minimal = "version: v1\nprimaryModel: jev\n"
    private val opinionOn = "opinion:\n  enabled: true\n  model: \"ollama:qwen3:30b\"\n"
    private val gateOn = "moodGate:\n  enabled: true\n  paths: [entry.opinion]\n"

    private fun refused(text: String): String = assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(text)) }.message!!

    @Test
    fun theShippedFileTurnsTheOpinionPathAndTheMoodGateOnWithANewVersion() {
        val r = TradingRulesLoader.load(null).rules
        assertEquals("2026-11-24.3", r.version)
        assertEquals(true, r.opinion.enabled)
        assertEquals("entry.opinion", r.opinion.id)
        assertEquals("ollama:qwen3:30b", r.opinion.model)
        assertEquals("opinion-v1", r.opinion.promptVersion)
        assertEquals(0, r.opinion.minProbability.compareTo("0.8".toBigDecimal()))
        assertEquals(20, r.opinion.smaDays)
        assertEquals(ExitPolicy.FIXED, r.opinion.exitPolicy)
        assertEquals(true, r.moodGate.enabled)
        assertEquals(listOf("entry.opinion"), r.moodGate.paths)
        assertEquals("mood-v1", r.moodGate.promptVersion)
        assertEquals(0, r.moodGate.neutralFactor.compareTo("0.5".toBigDecimal()))
        // 판정 경로와 돌파 경로는 그대로 켜져 있고, 나스닥 반감은 꺼져 있다(관문과 함께 켤 수 없다).
        assertEquals(true, r.entry.enabled)
        assertEquals(true, r.breakout.enabled)
        assertEquals(false, r.sizing.nasdaqHalving.enabled)
    }

    @Test
    fun aFileWithoutTheTwoSectionsRunsExactlyAsBeforeWithBothOff() {
        val r = TradingRulesLoader.load(file(minimal)).rules
        assertEquals(false, r.opinion.enabled)
        assertEquals(false, r.moodGate.enabled)
        assertEquals("", r.opinion.model)
    }

    @Test
    fun theSectionsAreRead() {
        val r =
            TradingRulesLoader
                .load(
                    file(
                        minimal + opinionOn + "  minProbability: 0.9\n  smaDays: 30\n" +
                            "moodGate:\n  enabled: true\n  paths: [entry.opinion]\n  neutralFactor: 0.25\n",
                    ),
                ).rules
        assertEquals(0, r.opinion.minProbability.compareTo("0.9".toBigDecimal()))
        assertEquals(30, r.opinion.smaDays)
        assertEquals(listOf("entry.opinion"), r.moodGate.paths)
        assertEquals(0, r.moodGate.neutralFactor.compareTo("0.25".toBigDecimal()))
    }

    @Test
    fun theEngineRefusesToStartWhenTheMoodGateAndNasdaqHalvingAreBothOn() {
        val m = refused(minimal + opinionOn + gateOn + "sizing:\n  nasdaqHalving:\n    enabled: true\n")
        assertTrue(m.contains("moodGate.enabled and sizing.nasdaqHalving.enabled"), m)
        // 하나만 켜면 시작한다
        TradingRulesLoader.load(file(minimal + "sizing:\n  nasdaqHalving:\n    enabled: true\n"))
        TradingRulesLoader.load(file(minimal + opinionOn + gateOn))
    }

    @Test
    fun badOpinionSettingsFailClosed() {
        assertTrue(refused(minimal + "opinion:\n  enabled: true\n").contains("opinion.model"))
        assertTrue(refused(minimal + "opinion:\n  enabled: true\n  model: \"\"\n").contains("model"))
        assertTrue(refused(minimal + opinionOn + "  promptVersion: \"\"\n").contains("promptVersion"))
        assertTrue(refused(minimal + opinionOn + "  minProbability: 0\n").contains("opinion.minProbability"))
        assertTrue(refused(minimal + opinionOn + "  minProbability: 1.2\n").contains("opinion.minProbability"))
        assertTrue(refused(minimal + opinionOn + "  id: entry.judgment_sma\n").contains("more than once"))
        assertTrue(refused(minimal + opinionOn + "  surprise: 1\n").contains("unknown key"))
        assertTrue(refused(minimal + opinionOn + "  exitPolicy: LEVEL\n").contains("exits"))
        assertTrue(refused(minimal + opinionOn + "  exitPolicy: SOMETIMES\n").contains("exitPolicy"))
    }

    @Test
    fun badMoodGateSettingsFailClosed() {
        assertTrue(refused(minimal + "moodGate:\n  paths: []\n").contains("moodGate.paths must not be empty"))
        assertTrue(refused(minimal + "moodGate:\n  paths: [entry.unknown]\n").contains("may only list the opinion path"))
        // 관문은 의견 경로에만 연결돼 있으므로 다른 진입 경로를 적으면 시작하지 않는다(fail open 방지).
        assertTrue(refused(minimal + "moodGate:\n  paths: [entry.opinion, entry.breakout]\n").contains("may only list the opinion path"))
        assertTrue(refused(minimal + "moodGate:\n  paths: [entry.judgment_sma]\n").contains("may only list the opinion path"))
        assertTrue(refused(minimal + "moodGate:\n  paths: entry.opinion\n").contains("must be a list"))
        assertTrue(refused(minimal + "moodGate:\n  neutralFactor: 0\n").contains("neutralFactor"))
        assertTrue(refused(minimal + "moodGate:\n  neutralFactor: 1.5\n").contains("neutralFactor"))
        assertTrue(refused(minimal + "moodGate:\n  enabled: true\n  promptVersion: \"\"\n").contains("promptVersion"))
        assertTrue(refused(minimal + "moodGate:\n  enabled: yes please\n").contains("true or false"))
        assertTrue(refused(minimal + "moodGate:\n  extra: 1\n").contains("unknown key"))
    }
}
