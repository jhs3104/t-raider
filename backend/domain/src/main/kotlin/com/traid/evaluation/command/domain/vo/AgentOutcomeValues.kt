package com.traid.evaluation.command.domain.vo

/** 채점하는 에이전트 (ADR-0021 9절). agent 컨텍스트의 enum을 가져오지 않고 evaluation이 따로 둔다. 표에는 [name]이 남는다. */
enum class ScoredAgent { DISCLOSURE, MARKET_MOOD, TRADE_OPINION }

/**
 * 채점 변형. 분위기는 합친 상태, 숫자만, LLM만을 따로 잰다. 협의의 초안은 [DRAFT]로 따로 재고 최종은 [MAIN]이다(ADR-0022 4절).
 * 나머지는 [MAIN]. 표에는 [wire]가 남는다.
 */
enum class ScoredVariant(
    val wire: String,
) {
    MAIN("main"),
    COMBINED("combined"),
    NUMERIC("numeric"),
    LLM("llm"),
    DRAFT("draft"),
}

/** 분위기의 상태. evaluation이 따로 둔다. 표의 label에는 [wire]가 남는다. */
enum class ScoredMood(
    val wire: String,
) {
    RISK_ON("risk_on"),
    NEUTRAL("neutral"),
    RISK_OFF("risk_off"),
    UNKNOWN("unknown"),
}
