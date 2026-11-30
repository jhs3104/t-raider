package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.vo.EngineKillReport
import com.traid.trading.command.domain.vo.KillLevel
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

class KillSwitchDisplayTest {
    private val now = Instant.parse("2026-11-23T01:00:00Z")
    private val maxAge = Duration.ofSeconds(90)
    private val none = KillSwitchState()

    private fun engine(
        level: KillLevel,
        cycleAgo: Long,
    ) = EngineKillReport(KillSwitchState(level, "r", now, "memory"), now.minusSeconds(cycleAgo))

    @Test
    fun resumeAfterAHaltRowIsNotRevivedByTheEnginesOlderReport() {
        // 사용자가 10초 전에 RESUME했다. 엔진의 마지막 순환은 20초 전이라 RESUME보다 앞선다.
        val d = KillSwitchPolicyService.displayed(none, now.minusSeconds(10), engine(KillLevel.HALT, 20), now, maxAge)
        assertEquals(KillLevel.NONE, d.level)
        assertEquals(KillLevel.NONE, d.requested)
        assertNull(d.source)
    }

    @Test
    fun aDeadEnginesOldReportIsIgnoredAndARestartedEngineDoesNotReviveAnOldRow() {
        val d = KillSwitchPolicyService.displayed(none, null, engine(KillLevel.HALT, 3600), now, maxAge)
        assertEquals(KillLevel.NONE, d.level)
        assertNull(d.engineObserved)
    }

    @Test
    fun aFreshEngineReportAfterTheLastChangeThatIsStrongerWins() {
        val d = KillSwitchPolicyService.displayed(none, now.minusSeconds(100), engine(KillLevel.HALT, 5), now, maxAge)
        assertEquals(KillLevel.HALT, d.level)
        assertEquals("engine(memory)", d.source)
        assertEquals(KillLevel.NONE, d.requested)
        assertEquals(KillLevel.HALT, d.engineObserved)
    }

    @Test
    fun anUnreadableRequestedStateIsHalt() {
        val d = KillSwitchPolicyService.displayed(null, null, null, now, maxAge)
        assertEquals(KillLevel.HALT, d.level)
        assertEquals("unreadable", d.source)
    }
}
