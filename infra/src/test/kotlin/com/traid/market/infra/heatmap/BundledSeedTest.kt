package com.traid.market.infra.heatmap

import com.traid.market.command.domain.HeatmapIndex
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BundledSeedTest {
    @Test
    fun parsesQuotedNamesAndTranslatesSectors() {
        val seed =
            BundledSeed(read = {
                "symbol,name,sector,weight\nAAPL,\"Apple, Inc\",Information Technology,7.5\n005930,삼성전자,정보기술,24\nBAD!,x,y,1\nZERO,z,Energy,0\n"
            })
        val items = seed.load(HeatmapIndex.SP500)!!.items

        assertEquals(listOf("AAPL", "005930"), items.map { it.symbol.value })
        assertEquals("Apple, Inc", items[0].name)
        assertEquals(listOf("정보기술", "정보기술"), items.map { it.sector })
    }

    @Test
    fun missingResourceIsNull() {
        assertNull(BundledSeed(read = { null }).load(HeatmapIndex.KOSPI200))
    }

    @Test
    fun bundledFilesLoadWithKoreanSectorsAndBiggestFirst() {
        val seed = BundledSeed()
        val minimum = mapOf(HeatmapIndex.SP500 to 400, HeatmapIndex.NASDAQ100 to 60, HeatmapIndex.KOSPI200 to 50)
        for (index in HeatmapIndex.entries) {
            val snapshot = assertNotNull(seed.load(index), "${index.slug} seed")
            assertTrue(snapshot.items.size >= minimum.getValue(index), "${index.slug} size ${snapshot.items.size}")
            assertTrue(snapshot.items.none { it.sector.any { c -> c in 'A'..'Z' || c in 'a'..'z' } }, "${index.slug} sectors in Korean")
            assertEquals(snapshot.items.size, snapshot.items.distinctBy { it.symbol }.size)
        }
        assertEquals(
            "AAPL",
            seed
                .load(HeatmapIndex.SP500)!!
                .items
                .first()
                .symbol.value,
        )
    }
}
