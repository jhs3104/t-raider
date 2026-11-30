package com.traid.evaluation.command.domain.vo

/** 채점하는 에이전트(ADR-0021 9절). 표에는 name이 남는다. */
enum class ScoredAgent { DISCLOSURE, MARKET_MOOD, TRADE_OPINION }

/** 협의의 초안은 DRAFT, 최종은 MAIN으로 따로 잰다(ADR-0022 4절). 표에는 wire가 남는다. */
enum class ScoredVariant(
    val wire: String,
) {
    MAIN("main"),
    COMBINED("combined"),
    NUMERIC("numeric"),
    LLM("llm"),
    DRAFT("draft"),
}

/** 표의 label에는 wire가 남는다. */
enum class ScoredMood(
    val wire: String,
) {
    RISK_ON("risk_on"),
    NEUTRAL("neutral"),
    RISK_OFF("risk_off"),
    UNKNOWN("unknown"),
}
