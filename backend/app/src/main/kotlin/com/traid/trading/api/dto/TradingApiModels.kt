package com.traid.trading.api.dto

import java.time.LocalDate

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

/** 비상 정지 요청. action은 PAUSE_ENTRIES(신규 매수 중지), HALT(전체 정지), RESUME(해제). RESUME은 confirm이 true여야 한다. */
data class KillSwitchRequest(
    val action: String? = null,
    val confirm: Boolean = false,
)

/** 백테스트 요청. priceOnly가 true면 판정 조건 없이 가격만 쓴다(결과에 그 사실이 남는다). */
data class BacktestRequest(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val priceOnly: Boolean = false,
    /** 비우면 규칙의 범위를 따른다(지수 구성 종목 또는 관심 종목). 적으면 그 종목만 쓴다(최대 30개). */
    val symbols: List<String>? = null,
    /**
     * 이 실행에서 켤 진입 경로의 규칙 ID(예: `entry.judgment_sma`, `entry.breakout`, 백테스트 전용 `entry.rebound`). 적지 않은 경로는 이 실행에서만 끈다. 비우면(null) 규칙 파일대로.
     * 빈 목록과 모르는 ID는 400이다. 규칙 파일과 운영 엔진의 규칙은 바뀌지 않는다.
     */
    val entryPaths: List<String>? = null,
    /** `FIXED`(고정 손절·익절) 또는 `LEVEL`(지지선 손절·저항선 목표). 비우면(null) 규칙 파일대로. 이 실행에만 적용된다. */
    val exitPolicy: String? = null,
    /**
     * 판정 경로의 차트 거름망(ADR-0024)을 이 실행에서만 켜거나(true) 끈다(false). 비우면(null) 규칙 파일대로.
     * 판정 경로를 끈 실행에서 true면 400이다. 결과의 `chartFilter`에 켰는지가 남는다.
     */
    val chartFilter: Boolean? = null,
)
