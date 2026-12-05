package com.traid.trading.command.domain.vo

object PlanKeys {
    const val EXIT_POLICY = "exitPolicy"
    const val STOP_PRICE = "stopPrice"
    const val TARGET_PRICE = "targetPrice"
    const val ATR = "atr"
    const val MAX_HOLDING = "maxHoldingTradingDays"
    const val HIT_ID = "hitId"
    const val PATH = "path"
    const val BAR_DATE = "barDate"

    /** 같은 의견으로 다시 사지 않는 기준이다(ADR-0021). */
    const val OPINION_ID = "opinionMessageId"
}
