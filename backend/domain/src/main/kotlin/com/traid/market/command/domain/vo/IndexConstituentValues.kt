package com.traid.market.command.domain.vo

import com.traid.common.Market
import com.traid.market.command.domain.entity.IndexConstituent
import java.time.Instant
import java.time.LocalDate

/** 나스닥100은 한투 종목 마스터에 비중이 없고 확인된 비중 출처도 없어서 히트맵으로 그리지 않는다(ADR-0015). slug는 API 경로와 DB 키로 쓴다. */
enum class HeatmapIndex(
    val slug: String,
    val label: String,
    val market: Market,
    val heatmap: Boolean = true,
) {
    SP500("sp500", "S&P500", Market.US),
    KOSPI200("kospi200", "코스피200", Market.KR),
    NASDAQ100("nasdaq100", "나스닥100", Market.US, heatmap = false),
    ;

    companion object {
        fun fromSlug(slug: String): HeatmapIndex? = entries.firstOrNull { it.heatmap && it.slug == slug }
    }
}

data class IndexConstituents(
    val index: HeatmapIndex,
    val items: List<IndexConstituent>,
    val source: String,
    val asOf: LocalDate?,
    val refreshedAt: Instant,
)
