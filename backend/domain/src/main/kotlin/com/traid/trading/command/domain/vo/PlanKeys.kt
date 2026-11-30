package com.traid.trading.command.domain.vo

/** 진입 주문의 입력 스냅샷에 남기는 계획 값의 이름. 체결로 보유 종목이 생길 때 이 값에서 정책을 옮긴다(규칙 평가기와 장부가 같은 이름을 쓴다). */
object PlanKeys {
    const val EXIT_POLICY = "exitPolicy"
    const val STOP_PRICE = "stopPrice"
    const val TARGET_PRICE = "targetPrice"
    const val ATR = "atr"
    const val MAX_HOLDING = "maxHoldingTradingDays"
    const val HIT_ID = "hitId"
    const val PATH = "path"

    /** 의견 경로(C)가 쓴 매매 의견의 메시지 ID. 같은 의견으로 다시 사지 않는 기준이다(ADR-0021). */
    const val OPINION_ID = "opinionMessageId"
}
