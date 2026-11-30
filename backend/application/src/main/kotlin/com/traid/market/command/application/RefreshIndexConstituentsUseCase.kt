package com.traid.market.command.application

import com.traid.market.command.domain.entity.IndexConstituent
import com.traid.market.command.domain.repository.IndexConstituentRepository
import com.traid.market.command.domain.vo.HeatmapIndex
import com.traid.market.command.domain.vo.IndexConstituents
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.LocalDate

data class ConstituentSnapshot(
    val items: List<IndexConstituent>,
    val source: String,
    val asOf: LocalDate?,
)

fun interface IndexConstituentSource {
    fun fetch(index: HeatmapIndex): ConstituentSnapshot?
}

fun interface IndexConstituentSeed {
    fun load(index: HeatmapIndex): ConstituentSnapshot?
}

/** 내려받기가 실패하거나 결과가 비정상적으로 작으면 마지막 정상 데이터를 그대로 둔다. */
class RefreshIndexConstituentsUseCase(
    private val source: IndexConstituentSource,
    private val seed: IndexConstituentSeed,
    private val repository: IndexConstituentRepository,
    private val clock: Clock,
    private val minimumSize: Map<HeatmapIndex, Int> = DEFAULT_MINIMUM,
) {
    private val log = LoggerFactory.getLogger(RefreshIndexConstituentsUseCase::class.java)

    fun seedEmpty(): List<HeatmapIndex> =
        HeatmapIndex.entries.filter { repository.count(it) == 0 }.filter { index ->
            val snapshot = seed.load(index)
            if (snapshot == null || snapshot.items.isEmpty()) {
                false
            } else {
                save(index, snapshot)
                true
            }
        }

    fun refresh(indexes: List<HeatmapIndex> = HeatmapIndex.entries): Map<HeatmapIndex, String> {
        val failed = linkedMapOf<HeatmapIndex, String>()
        for (index in indexes) {
            try {
                val snapshot = source.fetch(index) ?: continue
                val minimum = minimumSize[index] ?: 1
                if (snapshot.items.size < minimum) {
                    failed[index] = "too few constituents: ${snapshot.items.size}"
                    continue
                }
                save(index, snapshot)
            } catch (e: Exception) {
                failed[index] = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
        failed.forEach { (index, why) -> log.warn("Constituent refresh failed for {}: {}", index, why) }
        return failed
    }

    fun refreshEmpty() {
        val empty = HeatmapIndex.entries.filter { repository.count(it) == 0 }
        if (empty.isEmpty()) return
        seedEmpty()
        refresh(empty)
    }

    private fun save(
        index: HeatmapIndex,
        snapshot: ConstituentSnapshot,
    ) = repository.replace(
        IndexConstituents(index, snapshot.items.distinctBy { it.symbol }, snapshot.source, snapshot.asOf, clock.instant()),
    )

    companion object {
        val DEFAULT_MINIMUM =
            mapOf(HeatmapIndex.SP500 to 400, HeatmapIndex.KOSPI200 to 150, HeatmapIndex.NASDAQ100 to 95)
    }
}
