package com.traid.market.command.domain.entity

import com.traid.common.Symbol

/** 지수 구성 종목 한 줄. sector는 화면에 쓰는 한글 업종명, weight는 지수 안의 비중(%)이다. 비중 출처가 없는 지수(나스닥100)는 null이다. */
data class IndexConstituent(
    val symbol: Symbol,
    val name: String,
    val sector: String,
    val weight: Double?,
) {
    init {
        require(weight == null || (weight.isFinite() && weight > 0.0)) { "비중은 0보다 커야 한다: $weight" }
    }
}
