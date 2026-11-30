package com.traid.market.command.domain.entity

import com.traid.common.Symbol

/** weight는 지수 안의 비중(%)이다. 나스닥100은 비중 출처가 없어서 null이다. */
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
