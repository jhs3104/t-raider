package com.traid.account.command

import com.traid.account.command.application.WatchlistService
import com.traid.account.command.domain.entity.WatchlistItem
import com.traid.account.command.domain.repository.WatchlistRepository
import com.traid.common.Market
import com.traid.common.Symbol
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals

class WatchlistServiceTest {
    private class Mem : WatchlistRepository {
        val items = LinkedHashMap<Symbol, WatchlistItem>()

        override fun exists(symbol: Symbol) = symbol in items

        override fun save(item: WatchlistItem) {
            items[item.symbol] = item
        }

        override fun delete(symbol: Symbol) {
            items.remove(symbol)
        }

        override fun findAll() = items.values.toList()
    }

    @Test
    fun watchlistAddIsIdempotent() {
        var now = Instant.parse("2026-11-07T00:00:00Z")
        val clock =
            object : Clock() {
                override fun getZone() = ZoneOffset.UTC

                override fun withZone(zone: java.time.ZoneId) = this

                override fun instant() = now
            }
        val service = WatchlistService(Mem(), clock)
        service.add(Symbol("TSLA"), Market.US, "테슬라")
        now = now.plusSeconds(60)
        service.add(Symbol("TSLA"), Market.US, "다른 이름")
        val list = service.list()
        assertEquals(1, list.size)
        assertEquals("테슬라", list[0].name)
        assertEquals(Instant.parse("2026-11-07T00:00:00Z"), list[0].addedAt)
        service.remove(Symbol("TSLA"))
        assertEquals(0, service.list().size)
    }
}
