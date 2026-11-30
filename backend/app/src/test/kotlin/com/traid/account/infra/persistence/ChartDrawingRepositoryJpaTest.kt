package com.traid.account.infra.persistence

import com.traid.account.command.domain.entity.ChartDrawing
import com.traid.account.command.domain.repository.ChartDrawingRepository
import com.traid.account.command.domain.vo.DrawingInterval
import com.traid.account.command.domain.vo.DrawingKind
import com.traid.account.command.domain.vo.DrawingPoint
import com.traid.common.Symbol
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals

class ChartDrawingRepositoryJpaTest : DbTest() {
    @Autowired lateinit var repository: ChartDrawingRepository

    private val sym = Symbol("DRAWT")
    private val other = Symbol("DRAWU")
    private val t = Instant.parse("2026-11-07T00:00:00Z")

    private fun horizontal(
        s: Symbol,
        i: DrawingInterval,
        price: Double,
        at: Instant = t,
    ) = ChartDrawing(UUID.randomUUID(), s, i, DrawingKind.HORIZONTAL, price, null, null, at)

    @Test
    fun savesPerSymbolAndIntervalAndDeletes() {
        val h = horizontal(sym, DrawingInterval.DAILY, 100.5)
        val trend =
            ChartDrawing(
                UUID.randomUUID(),
                sym,
                DrawingInterval.DAILY,
                DrawingKind.TREND,
                null,
                DrawingPoint(t, 10.0),
                DrawingPoint(t.plusSeconds(86_400), 12.0),
                t.plusSeconds(1),
            )
        val minute = horizontal(sym, DrawingInterval.MINUTE, 7.0)
        val otherSym = horizontal(other, DrawingInterval.DAILY, 9.0)
        listOf(h, trend, minute, otherSym).forEach(repository::save)

        assertEquals(listOf(h, trend), repository.find(sym, DrawingInterval.DAILY))
        assertEquals(listOf(minute), repository.find(sym, DrawingInterval.MINUTE))

        repository.delete(other, h.id) // 다른 종목으로는 지워지지 않는다
        assertEquals(2, repository.find(sym, DrawingInterval.DAILY).size)
        repository.delete(sym, h.id)
        assertEquals(listOf(trend), repository.find(sym, DrawingInterval.DAILY))

        repository.deleteAll(sym, DrawingInterval.DAILY)
        assertEquals(emptyList(), repository.find(sym, DrawingInterval.DAILY))
        assertEquals(1, repository.find(sym, DrawingInterval.MINUTE).size)
        assertEquals(1, repository.find(other, DrawingInterval.DAILY).size)
    }
}
