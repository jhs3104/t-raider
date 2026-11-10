package com.traid.market.infra

import com.traid.common.Symbol
import com.traid.market.command.domain.HeatmapIndex
import com.traid.market.command.domain.IndexConstituent
import com.traid.market.command.domain.IndexConstituents
import com.traid.market.infra.persistence.IndexConstituentStore
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IndexConstituentStoreTest : DbTest() {
    @Autowired lateinit var store: IndexConstituentStore

    private val at = Instant.parse("2026-11-10T00:00:00Z")

    private fun set(
        index: HeatmapIndex,
        vararg rows: Pair<String, Double>,
    ) = IndexConstituents(
        index,
        rows.map { (s, w) -> IndexConstituent(Symbol(s), "이름$s", "정보기술", w) },
        "SPY",
        LocalDate.of(2026, 11, 9),
        at,
    )

    @Test
    fun replacesOneIndexAndLeavesOthers() {
        store.replace(set(HeatmapIndex.SP500, "AAPL" to 7.0, "MSFT" to 6.0))
        store.replace(set(HeatmapIndex.KOSPI200, "005930" to 24.0))
        store.replace(set(HeatmapIndex.SP500, "NVDA" to 6.5))

        assertEquals(1, store.count(HeatmapIndex.SP500))
        assertEquals(1, store.count(HeatmapIndex.KOSPI200))
        assertEquals(0, store.count(HeatmapIndex.NASDAQ100))
        val view = store.find("sp500")!!
        assertEquals(listOf("NVDA"), view.items.map { it.symbol.value })
        assertEquals("SPY", view.source)
        assertEquals(LocalDate.of(2026, 11, 9), view.asOf)
        assertEquals(at, view.refreshedAt)
        assertEquals(com.traid.common.Market.KR, store.find("kospi200")!!.market)
    }

    @Test
    fun unknownIndexIsNullAndEmptyIndexIsEmpty() {
        assertNull(store.find("dow"))
        assertEquals(emptyList(), store.find("nasdaq100")!!.items)
    }
}
