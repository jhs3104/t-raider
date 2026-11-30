package com.traid.trading.command.domain.vo

/** 탈락 사유 이름. 상태와 화면이 같은 이름을 쓴다. */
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

    /** 의견 경로(C): 앞의 경로(판정, 돌파)가 이미 고른 종목 (ADR-0021 10절). */
    const val TAKEN_BY_EARLIER_PATH = "taken_by_other_path"
    const val MOOD_RISK_OFF = "mood_risk_off"
    const val MOOD_UNAVAILABLE = "mood_unavailable"
    const val OPINION_USED = "opinion_already_used"

    /** 의견의 판단 보류 기준값이 의견 경로의 진입 확률 기준보다 높다(실행 중 확인, 그 경로만 끈다). */
    const val OPINION_THRESHOLD = "opinion_threshold_above_min_probability"
    const val OPINION_NOT_USABLE = "opinion_not_usable"

    /** 차트 거름망(ADR-0024 1절): 위 저항선까지 남은 자리가 모자라다, 내려오는 추세선 아래다, 일봉이 없거나 모자라다. */
    const val NO_ROOM_TO_RESISTANCE = "no_room_to_resistance"
    const val BELOW_FALLING_TRENDLINE = "below_falling_trendline"
    const val CHART_UNAVAILABLE = "chart_unavailable"

    /** 반등 경로(ADR-0024 2절, 백테스트 전용). */
    const val DRAWDOWN_TOO_SMALL = "drawdown_too_small"
    const val NO_CONFIRMED_LOW = "no_confirmed_low"
    const val BOUNCE_TOO_SMALL = "bounce_too_small"
    const val REBOUND_TOO_LATE = "rebound_too_late"
    const val REBOUND_USED = "rebound_already_used"

    /** 주문 때의 가격이 반등의 저점 이하다(반등이 무너졌다). */
    const val BELOW_REBOUND_LOW = "below_rebound_low"
}
