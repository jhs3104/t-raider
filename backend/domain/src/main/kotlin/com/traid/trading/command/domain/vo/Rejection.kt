package com.traid.trading.command.domain.vo

object Rejection {
    const val NOT_INDEX_MEMBER = "not_index_member"
    const val MEMBERSHIP_UNUSABLE = "membership_missing_or_stale"
    const val OVER_CAP = "over_candidate_cap"
    const val NO_QUOTE = "no_quote"
    const val STALE_QUOTE = "stale_quote"
    const val NOT_ABOVE_SMA = "not_above_sma"
    const val SHORT_HISTORY = "short_price_history"
    const val ALREADY_HELD_OR_OPEN = "held_or_order_open"
    const val JUDGMENT_USED = "judgment_already_used"
    const val BREAKOUT_USED = "breakout_already_used"
    const val NO_FX = "no_exchange_rate"
    const val TOO_SMALL = "quantity_below_one"
    const val MARKET_MISMATCH = "market_mismatch"
    const val NOT_CANDIDATE = "not_a_candidate"
    const val MARKET_CLOSED = "market_closed"
    const val NO_BREAKOUT = "no_breakout"
    const val LOW_VOLUME = "volume_too_low"
    const val NO_ROOM = "not_enough_room"
    const val NO_LEVEL_DATA = "no_level_data"
    const val STALE_BAR = "no_completed_bar"
    const val SCAN_ERROR = "scan_error"
    const val TAKEN_BY_OTHER_PATH = "taken_by_judgment_path"

    /** 앞의 경로가 이미 고른 종목(ADR-0021 10절). */
    const val TAKEN_BY_EARLIER_PATH = "taken_by_other_path"
    const val MOOD_RISK_OFF = "mood_risk_off"
    const val MOOD_UNAVAILABLE = "mood_unavailable"
    const val OPINION_USED = "opinion_already_used"

    const val OPINION_THRESHOLD = "opinion_threshold_above_min_probability"
    const val OPINION_NOT_USABLE = "opinion_not_usable"

    /** 차트 거름망(ADR-0024 1절). */
    const val NO_ROOM_TO_RESISTANCE = "no_room_to_resistance"
    const val BELOW_FALLING_TRENDLINE = "below_falling_trendline"
    const val CHART_UNAVAILABLE = "chart_unavailable"

    /** 반등 경로(ADR-0024 2절, 백테스트 전용). */
    const val DRAWDOWN_TOO_SMALL = "drawdown_too_small"
    const val NO_CONFIRMED_LOW = "no_confirmed_low"
    const val BOUNCE_TOO_SMALL = "bounce_too_small"
    const val REBOUND_TOO_LATE = "rebound_too_late"
    const val REBOUND_USED = "rebound_already_used"

    const val BELOW_REBOUND_LOW = "below_rebound_low"

    /** 눌림목 경로(ADR-0033, 설계 3.1). */
    const val NOT_IN_UPTREND = "not_in_uptrend"
    const val NOT_PULLED_BACK = "not_pulled_back"
    const val PULLBACK_TOO_DEEP = "pullback_too_deep"
    const val NO_SMA_TOUCH = "no_sma_touch"
    const val NOT_RESUMING = "not_resuming"
    const val PULLBACK_USED = "pullback_already_used"
    const val BELOW_PULLBACK_LOW = "below_pullback_low"

    /** 시장 추세 관문(설계 4절). 지수 일봉을 모르면 사지 않는다. */
    const val MARKET_TREND_DOWN = "market_trend_down"
    const val MARKET_TREND_UNKNOWN = "market_trend_unknown"

    /** 뉴스 관문(ADR-0035 3단계, 설계 4절). 판정·의견을 읽지 못하면 사지 않는다. */
    const val NEWS_NEGATIVE = "news_negative"
    const val OPINION_SELL = "opinion_sell"
    const val NEWS_GATE_UNKNOWN = "news_gate_unknown"

    /** 신호 채점(ADR-0033): 시가가 진입 지정가보다 높아 모의 증권사도 체결하지 않았을 신호(매수 가격 조정이 음수일 때만 생긴다). */
    const val NOT_FILLED_AT_OPEN = "not_filled_at_open"

    /** TEAM 장부의 울타리(ADR-0037 6절). */
    const val OUT_OF_SCOPE = "out_of_scope"
    const val TEAM_DECISION_EXPIRED = "team_decision_expired"
    const val TEAM_DECISION_USED = "team_decision_already_used"
    const val TEAM_SELL_NOT_HELD = "team_sell_not_held"

    /** 목표 비중이 종목당 한도(1)를 넘는다. 계약 뷰와 DB CHECK가 막아 보통은 오지 않는다. */
    const val TEAM_WEIGHT_OUT_OF_RANGE = "team_weight_out_of_range"
}
