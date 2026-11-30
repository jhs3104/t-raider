package com.traid.market.command.application

import com.traid.market.command.domain.entity.IndexConstituent
import com.traid.market.command.domain.repository.IndexConstituentRepository
import com.traid.market.command.domain.vo.HeatmapIndex
import com.traid.market.command.domain.vo.IndexConstituents
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.LocalDate

/** 출처에서 읽은 구성 종목. */
data class ConstituentSnapshot(
    val items: List<IndexConstituent>,
    val source: String,
    val asOf: LocalDate?,
)

/** 발행사가 공개한 보유 종목 파일에서 구성 종목을 받는다. 자동으로 받을 출처가 없는 지수는 null. */
fun interface IndexConstituentSource {
    fun fetch(index: HeatmapIndex): ConstituentSnapshot?
}

/** 저장소에 번들한 시드. DB가 비어 있을 때만 쓴다. */
fun interface IndexConstituentSeed {
    fun load(index: HeatmapIndex): ConstituentSnapshot?
}

/**
 * 지수 구성 종목을 갱신한다. 내려받기가 실패하거나 결과가 비정상적으로 작으면 마지막 정상 데이터를 그대로 둔다.
 * DB가 빈 지수는 먼저 시드로 채워 화면이 바로 나오게 한다.
 */
class RefreshIndexConstituentsService(
    private val source: IndexConstituentSource,
    private val seed: IndexConstituentSeed,
    private val repository: IndexConstituentRepository,
    private val clock: Clock,
    private val minimumSize: Map<HeatmapIndex, Int> = DEFAULT_MINIMUM,
) {
    private val log = LoggerFactory.getLogger(RefreshIndexConstituentsService::class.java)

    /** 비어 있는 지수를 시드로 채운다. 채운 지수를 돌려준다. */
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

    /** 내려받을 수 있는 지수를 모두 갱신한다. 실패한 지수는 이유와 함께 돌려주고 기존 데이터를 둔다. */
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

    /** 앱을 띄울 때: 빈 지수는 시드로 채우고, 그 지수만 내려받아 본다. */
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
