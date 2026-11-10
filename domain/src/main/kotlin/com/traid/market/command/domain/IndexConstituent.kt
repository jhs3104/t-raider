package com.traid.market.command.domain

import com.traid.common.Market
import com.traid.common.Symbol
import java.time.Instant
import java.time.LocalDate

/**
 * 히트맵으로 그리는 지수. slug는 API 경로와 DB 키로 쓴다.
 * 나스닥100은 확인된 구성 목록 출처가 없어 넣지 않았다(ADR-0015).
 */
enum class HeatmapIndex(
    val slug: String,
    val label: String,
    val market: Market,
) {
    SP500("sp500", "S&P500", Market.US),
    KOSPI200("kospi200", "코스피200", Market.KR),
    ;

    companion object {
        fun fromSlug(slug: String): HeatmapIndex? = entries.firstOrNull { it.slug == slug }
    }
}

/** 지수 구성 종목 한 줄. sector는 화면에 쓰는 한글 업종명, weight는 지수 안의 비중(%)이다. */
data class IndexConstituent(
    val symbol: Symbol,
    val name: String,
    val sector: String,
    val weight: Double,
) {
    init {
        require(weight.isFinite() && weight > 0.0) { "비중은 0보다 커야 한다: $weight" }
    }
}

/** 한 지수의 구성 종목 묶음과 그 출처. asOf는 출처 파일의 기준일(모르면 null). */
data class IndexConstituents(
    val index: HeatmapIndex,
    val items: List<IndexConstituent>,
    val source: String,
    val asOf: LocalDate?,
    val refreshedAt: Instant,
)

interface IndexConstituentRepository {
    /** 그 지수의 구성 종목을 통째로 바꾼다. */
    fun replace(constituents: IndexConstituents)

    fun count(index: HeatmapIndex): Int
}
