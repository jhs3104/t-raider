package com.traid.trading.api.dto

import java.time.LocalDate

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

/** 비상 정지 요청. RESUME(해제)은 confirm이 true여야 한다. */
data class KillSwitchRequest(
    val action: String? = null,
    val confirm: Boolean = false,
)

/** 공시 종류별 건수 세기(ADR-0034 1단계). 기간을 비우면 오늘까지 3년이다. */
data class DisclosureCountRequest(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
)

/** 공시 신호 채점(ADR-0034 2단계). 기간을 비우면 오늘까지 3년이다. */
data class DisclosureScoreRequest(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
)

/** 신호 채점(ADR-0033). 기간을 비우면 오늘까지 2년이다. */
data class SignalScoreRequest(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
)

/** 시작일을 옮기는 백테스트(ADR-0033). 가격만 쓴다. 진입 경로·매도 방식·차트 거름망은 일반 백테스트처럼 이 실행에만 적용한다. */
data class RollingBacktestRequest(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val entryPaths: List<String>? = null,
    val exitPolicy: String? = null,
    val chartFilter: Boolean? = null,
    /** 시장 추세 관문(ADR-0033). 비우면 끈 것과 켠 것을 둘 다 돌린다. */
    val marketTrendGate: Boolean? = null,
)

data class BacktestRequest(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val priceOnly: Boolean = false,
    val symbols: List<String>? = null,
    /** 이 실행에서만 적용한다. 규칙 파일과 운영 엔진의 규칙은 바뀌지 않는다. */
    val entryPaths: List<String>? = null,
    val exitPolicy: String? = null,
    val chartFilter: Boolean? = null,
)
