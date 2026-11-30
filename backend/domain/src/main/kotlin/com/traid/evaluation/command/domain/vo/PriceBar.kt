package com.traid.evaluation.command.domain.vo

import java.math.BigDecimal
import java.time.LocalDate

/** 적중 계산에 쓰는 일봉. 시가와 종가만 본다. */
data class PriceBar(
    val date: LocalDate,
    val open: BigDecimal,
    val close: BigDecimal,
)

/** 판정의 방향. 판정 컨텍스트의 enum을 가져오지 않고 같은 이름으로 따로 둔다. */
enum class Direction { POSITIVE, NEGATIVE, NEUTRAL }
