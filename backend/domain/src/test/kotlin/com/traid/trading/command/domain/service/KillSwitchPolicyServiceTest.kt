package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.repository.StoredKillState
import com.traid.trading.command.domain.vo.KillLevel
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KillSwitchPolicyServiceTest {
    private val now = Instant.parse("2026-11-19T01:00:00Z")

    private fun merge(
        file: Boolean?,
        stored: StoredKillState,
    ) = KillSwitchPolicyService.merge(file, "/x/STOP", stored, now)

    private fun value(level: KillLevel) = StoredKillState.Value(KillSwitchState(level, "r-$level", now, "db"))

    @Test
    fun noneWhenNoPathSaysStop() {
        assertEquals(KillLevel.NONE, merge(false, value(KillLevel.NONE)).level)
    }

    @Test
    fun theFileIsHaltAndAnUnknownFileIsHalt() {
        assertEquals(KillLevel.HALT, merge(true, value(KillLevel.NONE)).level)
        assertEquals("file", merge(true, value(KillLevel.NONE)).source)
        assertEquals("unreadable", merge(null, value(KillLevel.NONE)).source)
    }

    @Test
    fun aMissingOrUnreadableDatabaseRowIsHalt() {
        assertEquals(KillLevel.HALT, merge(false, StoredKillState.Missing).level)
        assertEquals(KillLevel.HALT, merge(false, StoredKillState.Unreadable).level)
    }

    @Test
    fun theStrongerLevelWinsAndSameLevelsKeepEveryReason() {
        assertEquals(KillLevel.PAUSE_ENTRIES, merge(false, value(KillLevel.PAUSE_ENTRIES)).level)
        assertEquals(KillLevel.HALT, merge(true, value(KillLevel.PAUSE_ENTRIES)).level)
        val both = merge(true, value(KillLevel.HALT))
        assertEquals("file+db", both.source)
        assertTrue(both.reason!!.contains("stop file present") && both.reason!!.contains("r-HALT"))
    }
}
