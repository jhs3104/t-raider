package com.traid.trading.command.domain.vo

import com.traid.trading.command.domain.entity.KillSwitchState
import java.time.Instant

/**
 * 비상 정지 단계 (ADR-0018).
 * PAUSE_ENTRIES(신규 매수 중지): 새 매수를 막고 살아 있는 진입 주문을 취소한다. 청산과 보호 주문은 계속 돈다.
 * HALT(전체 정지): 보호 주문을 포함해 살아 있는 주문을 모두 취소하고 아무 주문도 내지 않는다. 보유 종목은 그대로 둔다.
 */
enum class KillLevel { NONE, PAUSE_ENTRIES, HALT }

/** 엔진이 상태 줄에 쓴 정지 단계와 그 순환 시각. */
data class EngineKillReport(
    val state: KillSwitchState,
    val lastCycleAt: Instant?,
)

/** [level]은 화면에 보이는 실효 단계, [requested]는 앱이 읽은 요청, [engineObserved]는 최근 순환에서 엔진이 본 단계(없으면 null). */
data class DisplayedKill(
    val level: KillLevel,
    val source: String?,
    val reason: String?,
    val requested: KillLevel,
    val engineObserved: KillLevel?,
)
