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

    /** TEAM 주문의 입력 기록(ADR-0037 8절). 같은 (결정 ID, seq)로 다시 주문하지 않는 기준이기도 하다. */
    const val TEAM_DECISION_ID = "teamDecisionId"
    const val TEAM_MEETING_ID = "teamMeetingId"
    const val TEAM_DECISION_SEQ = "teamDecisionSeq"

    /** TEAM 매수의 보호 손절은 체결 뒤 평균 체결가로 다시 정한다(ADR-0037 6절). 그때 쓸 팀 손절가와 주문 시점의 범위다. */
    const val TEAM_STOP_PRICE = "teamStopPrice"
    const val TEAM_MIN_STOP_PCT = "teamMinStopPct"
    const val TEAM_MAX_STOP_PCT = "teamMaxStopPct"
    const val TEAM_DEFAULT_STOP_PCT = "teamDefaultStopPct"
}
