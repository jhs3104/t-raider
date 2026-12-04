package com.traid.trading.command.domain.vo

/** 공시 종류 규칙(ADR-0034 1절). 국내 DART 공시의 보고서 이름으로만 정한다. AI 판단이 아니고 주문도 아니다. */
enum class DisclosureSignalKind {
    /** 자사주 취득·소각. 진입 신호로 시험. */
    SHAREHOLDER_RETURN,

    /** 단일판매·공급계약. 진입 신호로 시험. */
    SUPPLY_CONTRACT,

    /** 유상증자·전환사채·신주인수권부사채. 관문 후보(사지 않기). */
    DILUTION,
}
