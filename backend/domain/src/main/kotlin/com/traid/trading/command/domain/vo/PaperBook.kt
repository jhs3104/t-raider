package com.traid.trading.command.domain.vo

/**
 * 모의 장부(ADR-0037). 장부마다 주문, 보유 종목, 하루 장부, 청산 거래, 한도 사용량을 따로 갖고 한도 숫자는 같다.
 * 비상 정지는 두 장부에 같이 걸린다. 값은 DB의 `book` 열 CHECK와 같다(V44).
 */
enum class PaperBook {
    /** 차트 규칙으로 사고 가격 규칙으로 판다(ADR-0035). */
    RULES,

    /** 에이전트 팀이 사고판다(ADR-0037). 1단계에서는 아무것도 사지 않는다. */
    TEAM,
}
