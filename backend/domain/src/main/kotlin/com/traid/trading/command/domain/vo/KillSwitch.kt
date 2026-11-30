package com.traid.trading.command.domain.vo

import com.traid.trading.command.domain.entity.KillSwitchState
import java.time.Instant

/** 비상 정지 단계(ADR-0018). PAUSE_ENTRIES는 신규 매수를 막고 진입 주문을 취소하며 청산·보호 주문은 계속 돈다. HALT는 보호 주문까지 모두 취소하고 아무 주문도 내지 않는다. 보유 종목은 그대로 둔다. */
enum class KillLevel { NONE, PAUSE_ENTRIES, HALT }

data class EngineKillReport(
    val state: KillSwitchState,
    val lastCycleAt: Instant?,
)

data class DisplayedKill(
    val level: KillLevel,
    val source: String?,
    val reason: String?,
    val requested: KillLevel,
    val engineObserved: KillLevel?,
)
