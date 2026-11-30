package com.traid.evaluation.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol

/** 사람이 정한 정답. 모델 판정(Verdict)과는 다른 타입이라 섞이지 않는다. */
enum class LabelValue { POSITIVE, NEGATIVE, NEUTRAL }

/** 정답을 붙이는 대상: 종목, 또는 종목이 null이면 그 시장 전체. */
data class LabelTarget(
    val symbol: Symbol?,
    val market: Market,
)
