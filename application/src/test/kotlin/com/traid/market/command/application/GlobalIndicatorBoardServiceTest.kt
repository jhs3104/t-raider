package com.traid.market.command.application

import com.traid.market.command.domain.GlobalIndicatorId
import com.traid.market.command.domain.GlobalIndicatorSnapshot
import com.traid.market.command.domain.Granularity
import com.traid.market.command.domain.IndicatorGroup
import com.traid.support.toss.MutableClock
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlobalIndicatorBoardServiceTest {
    private val clock = MutableClock(Instant.parse("2026-11-07T06:00:00Z"))

    private class Stub(
        private val ids: Set<GlobalIndicatorId>,
        private val fail: Set<GlobalIndicatorId> = emptySet(),
    ) : GlobalIndicatorProvider {
        var calls = 0

        override fun supports(id: GlobalIndicatorId) = id in ids

        override fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
            calls++
            if (id in fail) error("boom")
            return GlobalIndicatorSnapshot(id, BigDecimal(calls), null, null, null, Granularity.DAILY, emptyList(), "stub", true)
        }
    }

    @Test
    fun boardOrdersByEnumAndGroups() {
        // 제공자 순서를 뒤섞어도 순서는 GlobalIndicatorId 선언 순서이고, 같은 묶음끼리 이어진다.
        val mine = setOf(GlobalIndicatorId.KOSPI, GlobalIndicatorId.BITCOIN, GlobalIndicatorId.US_2Y)
        val board = GlobalIndicatorBoardService(listOf(Stub(mine), Stub(GlobalIndicatorId.entries.toSet() - mine)), clock).board()
        assertEquals(GlobalIndicatorId.entries, board.map { it.id })
        assertEquals(16, board.size)
        val groups = board.map { it.id.group }
        assertEquals(groups.sortedBy { it.ordinal }, groups, "같은 묶음끼리 이어진다")
        assertEquals(listOf("미국 위험 신호", "금리 · 환율", "국내 지수", "원자재 · 코인"), IndicatorGroup.entries.map { it.label })
    }

    @Test
    fun failedProviderDoesNotBreakBoard() {
        val ok = Stub(GlobalIndicatorId.entries.toSet() - GlobalIndicatorId.VIX)
        val bad = Stub(setOf(GlobalIndicatorId.VIX), fail = setOf(GlobalIndicatorId.VIX))
        val board = GlobalIndicatorBoardService(listOf(ok, bad), clock).board()
        val vix = board.first { it.id == GlobalIndicatorId.VIX }
        assertNull(vix.value)
        assertTrue(vix.configured)
        assertTrue(vix.series.isEmpty())
        assertTrue(board.filter { it.id != GlobalIndicatorId.VIX }.all { it.value != null })
    }

    @Test
    fun noProviderMeansUnconfigured() {
        val board = GlobalIndicatorBoardService(listOf(Stub(setOf(GlobalIndicatorId.KOSPI))), clock).board()
        val gold = board.first { it.id == GlobalIndicatorId.GOLD }
        assertFalse(gold.configured)
        assertEquals("출처 미설정", gold.source)
        assertNull(gold.value)
        assertTrue(board.first { it.id == GlobalIndicatorId.KOSPI }.configured)
    }

    @Test
    fun cachesFor60Seconds() {
        val p = Stub(GlobalIndicatorId.entries.toSet())
        val service = GlobalIndicatorBoardService(listOf(p), clock)
        service.board()
        assertEquals(16, p.calls)
        clock.now = clock.now.plus(Duration.ofSeconds(59))
        service.board()
        assertEquals(16, p.calls)
        clock.now = clock.now.plusSeconds(2)
        service.board()
        assertEquals(32, p.calls)
    }
}
