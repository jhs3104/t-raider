package com.traid.market.command.application

import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndexQuote
import com.traid.testsupport.MutableClock
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IndexBoardServiceTest {
    private val clock = MutableClock(Instant.parse("2026-11-06T06:00:00Z"))

    private class Stub(
        private val ids: Set<IndexId>,
        private val fail: Set<IndexId> = emptySet(),
    ) : IndexQuoteProvider {
        var calls = 0

        override fun supports(id: IndexId) = id in ids

        override fun quote(id: IndexId): IndexQuote {
            calls++
            if (id in fail) error("boom")
            return IndexQuote(id, BigDecimal(calls), null, null, null, null, "stub", true)
        }
    }

    @Test
    fun ordersUsThenNightThenKospi() {
        // 제공자 순서를 뒤섞어도 화면 순서는 IndexId 선언 순서다.
        val a = Stub(setOf(IndexId.KOSPI, IndexId.NASDAQ100))
        val b = Stub(setOf(IndexId.KOSPI200_NIGHT_FUTURES, IndexId.SP500, IndexId.NASDAQ_COMPOSITE))
        val board = IndexBoardService(listOf(a, b), clock).board()
        assertEquals(
            listOf(
                IndexId.NASDAQ_COMPOSITE,
                IndexId.SP500,
                IndexId.NASDAQ100,
                IndexId.KOSPI200_NIGHT_FUTURES,
                IndexId.KOSPI,
            ),
            board.map { it.id },
        )
    }

    @Test
    fun cachesFor60Seconds() {
        val p = Stub(IndexId.entries.toSet())
        val s = IndexBoardService(listOf(p), clock)
        s.board()
        clock.now = clock.now.plusSeconds(59)
        s.board()
        assertEquals(5, p.calls)
        clock.now = clock.now.plusSeconds(2)
        s.board()
        assertEquals(10, p.calls)
    }

    @Test
    fun failedProviderYieldsEmptyValueNotCrash() {
        val p = Stub(IndexId.entries.toSet(), fail = setOf(IndexId.SP500))
        val q = IndexBoardService(listOf(p), clock).board().first { it.id == IndexId.SP500 }
        assertNull(q.value)
        assertTrue(q.configured)
    }

    @Test
    fun idWithoutProviderIsUnconfigured() {
        val p = Stub(setOf(IndexId.KOSPI))
        val q = IndexBoardService(listOf(p), clock).board().first { it.id == IndexId.SP500 }
        assertFalse(q.configured)
        assertNull(q.value)
    }
}
