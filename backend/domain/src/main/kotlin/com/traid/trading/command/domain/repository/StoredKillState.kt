package com.traid.trading.command.domain.repository

import com.traid.trading.command.domain.entity.KillSwitchState

sealed interface StoredKillState {
    data class Value(
        val state: KillSwitchState,
    ) : StoredKillState

    /** 줄이 없으면 이상한 상태라서 정지로 본다(fail closed). */
    data object Missing : StoredKillState

    data object Unreadable : StoredKillState
}
