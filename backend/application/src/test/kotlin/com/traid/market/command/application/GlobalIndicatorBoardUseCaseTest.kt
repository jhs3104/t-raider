package com.traid.market.command.application

import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.GlobalIndicatorSnapshot
import com.traid.market.command.domain.vo.Granularity
import com.traid.market.command.domain.vo.IndicatorGroup
import com.traid.testsupport.MutableClock
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlobalIndicatorBoardUseCaseTest {
    private val clock = MutableClock(Instant.parse("2026-11-07T06:00:00Z"))

    private class Stub(
        private val ids: Set<GlobalIndicatorId>,
        private val fail: Set<GlobalIndicatorId> = emptySet(),
        private val granularity: Granularity = Granularity.DAILY,
        private val delayMs: Long = 0,
    ) : GlobalIndicatorProvider {
        @Volatile var failAll = false
        private val counter =
            java.util.concurrent.atomic
                .AtomicInteger()
        val calls get() = counter.get()

        override fun supports(id: GlobalIndicatorId) = id in ids

        override fun snapshot(id: GlobalIndicatorId): GlobalIndicatorSnapshot {
            val n = counter.incrementAndGet()
            if (delayMs > 0) Thread.sleep(delayMs)
            if (id in fail || failAll) error("boom")
            return GlobalIndicatorSnapshot(id, BigDecimal(n), null, null, null, granularity, emptyList(), "stub", true)
        }
    }

    @Test
    fun boardOrdersByEnumAndGroups() {
        // 제공자 순서를 뒤섞어도 순서는 GlobalIndicatorId 선언 순서이고, 같은 묶음끼리 이어진다.
        val mine = setOf(GlobalIndicatorId.KOSPI, GlobalIndicatorId.BITCOIN, GlobalIndicatorId.US_2Y)
        val board = GlobalIndicatorBoardUseCase(listOf(Stub(mine), Stub(GlobalIndicatorId.entries.toSet() - mine)), clock).board()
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
        val board = GlobalIndicatorBoardUseCase(listOf(ok, bad), clock).board()
        val vix = board.first { it.id == GlobalIndicatorId.VIX }
        assertNull(vix.value)
        assertTrue(vix.configured)
        assertTrue(vix.series.isEmpty())
        assertTrue(board.filter { it.id != GlobalIndicatorId.VIX }.all { it.value != null })
    }

    @Test
    fun noProviderMeansUnconfigured() {
        val board = GlobalIndicatorBoardUseCase(listOf(Stub(setOf(GlobalIndicatorId.KOSPI))), clock).board()
        val gold = board.first { it.id == GlobalIndicatorId.GOLD }
        assertFalse(gold.configured)
        assertEquals("출처 미설정", gold.source)
        assertNull(gold.value)
        assertTrue(board.first { it.id == GlobalIndicatorId.KOSPI }.configured)
    }

    @Test
    fun cachesFor60Seconds() {
        val p = Stub(GlobalIndicatorId.entries.toSet(), granularity = Granularity.INTRADAY)
        val service = GlobalIndicatorBoardUseCase(listOf(p), clock)
        service.board()
        assertEquals(16, p.calls)
        clock.now = clock.now.plus(Duration.ofSeconds(59))
        service.board()
        assertEquals(16, p.calls)
        clock.now = clock.now.plusSeconds(2)
        service.board()
        assertEquals(32, p.calls)
    }

    @Test
    fun dailyIndicatorsAreCachedLonger() {
        val p = Stub(GlobalIndicatorId.entries.toSet())
        val service = GlobalIndicatorBoardUseCase(listOf(p), clock)
        service.board()
        clock.now = clock.now.plus(Duration.ofMinutes(14))
        service.board()
        assertEquals(16, p.calls)
        clock.now = clock.now.plus(Duration.ofMinutes(2))
        service.board()
        assertEquals(32, p.calls)
    }

    @Test
    fun loadsIndicatorsInParallel() {
        val p = Stub(GlobalIndicatorId.entries.toSet(), delayMs = 200)
        val service = GlobalIndicatorBoardUseCase(listOf(p), clock)
        val started = System.nanoTime()
        service.board()
        val ms = (System.nanoTime() - started) / 1_000_000
        // 순차였다면 16 x 200ms = 3200ms 이상
        assertTrue(ms < 1500, "병렬로 읽어야 한다: ${ms}ms")
    }

    @Test
    fun slowIndicatorTimesOutWithoutBlockingBoard() {
        val slow = Stub(setOf(GlobalIndicatorId.GOLD), delayMs = 3000)
        val fast = Stub(GlobalIndicatorId.entries.toSet() - GlobalIndicatorId.GOLD)
        val service = GlobalIndicatorBoardUseCase(listOf(slow, fast), clock, Duration.ofMillis(300))
        val started = System.nanoTime()
        val board = service.board()
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2000)
        val gold = board.first { it.id == GlobalIndicatorId.GOLD }
        assertNull(gold.value)
        assertTrue(gold.configured)
        assertTrue(board.filter { it.id != GlobalIndicatorId.GOLD }.all { it.value != null })
    }

    @Test
    fun failedRefreshKeepsLastGoodValue() {
        val p = Stub(GlobalIndicatorId.entries.toSet(), granularity = Granularity.INTRADAY)
        val service = GlobalIndicatorBoardUseCase(listOf(p), clock)
        val first = service.board().first { it.id == GlobalIndicatorId.GOLD }
        p.failAll = true
        clock.now = clock.now.plusSeconds(61)
        val second = service.board().first { it.id == GlobalIndicatorId.GOLD }
        assertEquals(first.value, second.value)
    }
}
