package com.traid.trading.infra.file

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** ADR-0037 3단계: 규칙 파일의 team 절. 모르는 키와 ADR보다 느슨한 울타리는 엔진이 뜨지 않게 한다(fail closed). */
class TradingRulesTeamLoaderTest {
    @TempDir lateinit var dir: Path

    private fun file(text: String): String = dir.resolve("rules-${text.hashCode()}.yml").also { Files.writeString(it, text) }.toString()

    private val minimal = "version: v1\nprimaryModel: jev\n"

    private fun refused(text: String): String = assertFailsWith<TradingRulesException> { TradingRulesLoader.load(file(text)) }.message!!

    @Test
    fun theTeamSectionIsRead() {
        val t =
            TradingRulesLoader
                .load(
                    file(
                        minimal +
                            "team:\n  enabled: true\n  defaultStopPct: 4\n  minStopPct: 3\n  maxStopPct: 8\n  maxHoldingTradingDays: 15\n",
                    ),
                ).rules.team
        assertEquals(true, t.enabled)
        assertEquals(0, t.defaultStopPct.compareTo("4".toBigDecimal()))
        assertEquals(0, t.minStopPct.compareTo("3".toBigDecimal()))
        assertEquals(0, t.maxStopPct.compareTo("8".toBigDecimal()))
        assertEquals(15, t.maxHoldingTradingDays)
    }

    @Test
    fun withoutTheSectionTheTeamIsOffWithTheAdrFence() {
        val t = TradingRulesLoader.load(file(minimal)).rules.team
        assertEquals(false, t.enabled)
        assertEquals(0, t.defaultStopPct.compareTo("5".toBigDecimal()))
        assertEquals(0, t.minStopPct.compareTo("2".toBigDecimal()))
        assertEquals(0, t.maxStopPct.compareTo("10".toBigDecimal()))
        assertEquals(20, t.maxHoldingTradingDays)
    }

    @Test
    fun anUnknownTeamKeyIsRefused() {
        val m = refused(minimal + "team:\n  enabled: true\n  maxWeight: 2\n")
        assertTrue(m.contains("unknown key(s) in 'team'") && m.contains("maxWeight"), m)
        assertTrue(refused(minimal + "team: true\n").contains("'team' must be a mapping"))
    }

    @Test
    fun aFenceLooserThanTheAdrIsRefused() {
        assertTrue(refused(minimal + "team:\n  minStopPct: 1.5\n").contains("team.minStopPct"))
        assertTrue(refused(minimal + "team:\n  maxStopPct: 12\n").contains("team.maxStopPct"))
        assertTrue(refused(minimal + "team:\n  maxHoldingTradingDays: 0\n").contains("team.maxHoldingTradingDays"))
        assertTrue(refused(minimal + "team:\n  maxHoldingTradingDays: 21\n").contains("team.maxHoldingTradingDays"))
        assertTrue(refused(minimal + "team:\n  defaultStopPct: 11\n").contains("team.defaultStopPct"))
        assertTrue(refused(minimal + "team:\n  minStopPct: 6\n  maxStopPct: 6\n  defaultStopPct: 6\n").contains("team.minStopPct"))
    }
}
