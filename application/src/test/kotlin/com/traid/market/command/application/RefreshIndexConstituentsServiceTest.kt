package com.traid.market.command.application

import com.traid.common.Symbol
import com.traid.market.command.domain.HeatmapIndex
import com.traid.market.command.domain.IndexConstituent
import com.traid.market.command.domain.IndexConstituentRepository
import com.traid.market.command.domain.IndexConstituents
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RefreshIndexConstituentsServiceTest {
    private class MemoryRepo : IndexConstituentRepository {
        val rows = mutableMapOf<HeatmapIndex, IndexConstituents>()

        override fun replace(constituents: IndexConstituents) {
            rows[constituents.index] = constituents
        }

        override fun count(index: HeatmapIndex) = rows[index]?.items?.size ?: 0
    }

    private val clock = Clock.fixed(Instant.parse("2026-11-10T00:00:00Z"), ZoneOffset.UTC)

    private fun snapshot(
        n: Int,
        source: String,
    ) = ConstituentSnapshot(
        (1..n).map { IndexConstituent(Symbol("T$it"), "종목$it", "정보기술", it.toDouble()) },
        source,
        LocalDate.of(2026, 11, 9),
    )

    private val seed = IndexConstituentSeed { snapshot(5, "seed-${it.slug}") }
    private val min = mapOf(HeatmapIndex.SP500 to 3)

    @Test
    fun seedsOnlyEmptyIndexes() {
        val repo = MemoryRepo()
        repo.replace(IndexConstituents(HeatmapIndex.SP500, snapshot(4, "live").items, "live", null, clock.instant()))
        val seeded = RefreshIndexConstituentsService({ null }, seed, repo, clock, min).seedEmpty()

        assertEquals(listOf(HeatmapIndex.NASDAQ100, HeatmapIndex.KOSPI200), seeded)
        assertEquals("live", repo.rows.getValue(HeatmapIndex.SP500).source)
        assertEquals("seed-kospi200", repo.rows.getValue(HeatmapIndex.KOSPI200).source)
    }

    @Test
    fun keepsLastGoodDataWhenDownloadFails() {
        val repo = MemoryRepo()
        val service = RefreshIndexConstituentsService({ throw IllegalStateException("down") }, seed, repo, clock, min)
        service.seedEmpty()
        val failed = service.refresh()

        assertEquals(setOf(HeatmapIndex.SP500, HeatmapIndex.NASDAQ100, HeatmapIndex.KOSPI200), failed.keys)
        assertEquals("seed-sp500", repo.rows.getValue(HeatmapIndex.SP500).source)
        assertEquals(5, repo.count(HeatmapIndex.SP500))
    }

    @Test
    fun keepsLastGoodDataWhenResultIsTooSmall() {
        val repo = MemoryRepo()
        val service = RefreshIndexConstituentsService({ snapshot(2, "tiny") }, seed, repo, clock, min)
        service.seedEmpty()
        val failed = service.refresh(listOf(HeatmapIndex.SP500))

        assertTrue(failed.getValue(HeatmapIndex.SP500).startsWith("too few"))
        assertEquals("seed-sp500", repo.rows.getValue(HeatmapIndex.SP500).source)
    }

    @Test
    fun replacesWithDownloadedData() {
        val repo = MemoryRepo()
        val service =
            RefreshIndexConstituentsService({
                if (it ==
                    HeatmapIndex.SP500
                ) {
                    snapshot(4, "live")
                } else {
                    null
                }
            }, seed, repo, clock, min)
        service.seedEmpty()
        val failed = service.refresh()

        assertEquals(emptyMap(), failed)
        assertEquals("live", repo.rows.getValue(HeatmapIndex.SP500).source)
        assertEquals("seed-nasdaq100", repo.rows.getValue(HeatmapIndex.NASDAQ100).source)
    }

    @Test
    fun refreshEmptyFillsSeedThenTriesDownloadOnlyForEmptyIndexes() {
        val repo = MemoryRepo()
        repo.replace(IndexConstituents(HeatmapIndex.NASDAQ100, snapshot(4, "live").items, "live", null, clock.instant()))
        val asked = mutableListOf<HeatmapIndex>()
        RefreshIndexConstituentsService({
            asked += it
            null
        }, seed, repo, clock, min).refreshEmpty()

        assertEquals(listOf(HeatmapIndex.SP500, HeatmapIndex.KOSPI200), asked)
        assertEquals("seed-sp500", repo.rows.getValue(HeatmapIndex.SP500).source)
        assertEquals("live", repo.rows.getValue(HeatmapIndex.NASDAQ100).source)
    }
}
