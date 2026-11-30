package com.traid.market.command.application

import com.traid.common.Symbol
import com.traid.market.command.domain.entity.IndexConstituent
import com.traid.market.command.domain.repository.IndexConstituentRepository
import com.traid.market.command.domain.vo.HeatmapIndex
import com.traid.market.command.domain.vo.IndexConstituents
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RefreshIndexConstituentsUseCaseTest {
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
        val seeded = RefreshIndexConstituentsUseCase({ null }, seed, repo, clock, min).seedEmpty()

        assertEquals(listOf(HeatmapIndex.KOSPI200, HeatmapIndex.NASDAQ100), seeded)
        assertEquals("live", repo.rows.getValue(HeatmapIndex.SP500).source)
        assertEquals("seed-kospi200", repo.rows.getValue(HeatmapIndex.KOSPI200).source)
    }

    @Test
    fun keepsLastGoodDataWhenDownloadFails() {
        val repo = MemoryRepo()
        val service = RefreshIndexConstituentsUseCase({ throw IllegalStateException("down") }, seed, repo, clock, min)
        service.seedEmpty()
        val failed = service.refresh()

        assertEquals(setOf(HeatmapIndex.SP500, HeatmapIndex.KOSPI200, HeatmapIndex.NASDAQ100), failed.keys)
        assertEquals("seed-sp500", repo.rows.getValue(HeatmapIndex.SP500).source)
        assertEquals(5, repo.count(HeatmapIndex.SP500))
    }

    @Test
    fun keepsLastGoodDataWhenResultIsTooSmall() {
        val repo = MemoryRepo()
        val service = RefreshIndexConstituentsUseCase({ snapshot(2, "tiny") }, seed, repo, clock, min)
        service.seedEmpty()
        val failed = service.refresh(listOf(HeatmapIndex.SP500))

        assertTrue(failed.getValue(HeatmapIndex.SP500).startsWith("too few"))
        assertEquals("seed-sp500", repo.rows.getValue(HeatmapIndex.SP500).source)
    }

    @Test
    fun replacesWithDownloadedData() {
        val repo = MemoryRepo()
        val service =
            RefreshIndexConstituentsUseCase({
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
        assertEquals("seed-kospi200", repo.rows.getValue(HeatmapIndex.KOSPI200).source)
    }

    @Test
    fun refreshEmptyFillsSeedThenTriesDownloadOnlyForEmptyIndexes() {
        val repo = MemoryRepo()
        repo.replace(IndexConstituents(HeatmapIndex.KOSPI200, snapshot(4, "live").items, "live", null, clock.instant()))
        val asked = mutableListOf<HeatmapIndex>()
        RefreshIndexConstituentsUseCase({
            asked += it
            null
        }, seed, repo, clock, min).refreshEmpty()

        assertEquals(listOf(HeatmapIndex.SP500, HeatmapIndex.NASDAQ100), asked)
        assertEquals("seed-sp500", repo.rows.getValue(HeatmapIndex.SP500).source)
        assertEquals("live", repo.rows.getValue(HeatmapIndex.KOSPI200).source)
    }

    private fun nasdaq(n: Int) =
        ConstituentSnapshot(
            (1..n).map {
                IndexConstituent(Symbol("N$it"), "n$it", "-", null)
            },
            "KIS frgn_code.mst",
            null,
        )

    @Test
    fun nasdaq100IsStoredWithoutWeightsAndTheLastGoodSetSurvivesAFailedRefresh() {
        val repo = MemoryRepo()
        val ok = RefreshIndexConstituentsUseCase({ if (it == HeatmapIndex.NASDAQ100) nasdaq(101) else null }, { null }, repo, clock)
        assertEquals(emptyMap(), ok.refresh(listOf(HeatmapIndex.NASDAQ100)))
        assertEquals(101, repo.count(HeatmapIndex.NASDAQ100))
        assertEquals(
            null,
            repo.rows
                .getValue(HeatmapIndex.NASDAQ100)
                .items
                .first()
                .weight,
        )

        // 파서가 정상 범위를 벗어난 파일을 거절해(예외) 마지막 정상 데이터를 둔다.
        val broken = RefreshIndexConstituentsUseCase({ throw IllegalStateException("count 7 out of range") }, { null }, repo, clock)
        val failed = broken.refresh(listOf(HeatmapIndex.NASDAQ100))
        assertTrue(failed.getValue(HeatmapIndex.NASDAQ100).contains("out of range"))
        assertEquals(101, repo.count(HeatmapIndex.NASDAQ100))

        // 서비스 자신도 너무 작은 결과는 받지 않는다(95 미만).
        val tiny = RefreshIndexConstituentsUseCase({ nasdaq(50) }, { null }, repo, clock)
        assertTrue(tiny.refresh(listOf(HeatmapIndex.NASDAQ100)).getValue(HeatmapIndex.NASDAQ100).startsWith("too few"))
        assertEquals(101, repo.count(HeatmapIndex.NASDAQ100))
    }

    @Test
    fun nasdaq100IsNotAHeatmapIndex() {
        assertEquals(null, HeatmapIndex.fromSlug("nasdaq100"))
        assertEquals(HeatmapIndex.SP500, HeatmapIndex.fromSlug("sp500"))
    }
}
