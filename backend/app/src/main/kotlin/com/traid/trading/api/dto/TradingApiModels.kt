package com.traid.trading.api.dto

import java.time.LocalDate

// 화면(web)이 그대로 쓰는 JSON 모양. 필드 이름을 바꾸면 화면이 깨진다.

/** 비상 정지 요청. RESUME(해제)은 confirm이 true여야 한다. */
data class KillSwitchRequest(
    val action: String? = null,
    val confirm: Boolean = false,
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
