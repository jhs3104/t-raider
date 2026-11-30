package com.traid.trading.command.domain.repository

import com.traid.trading.command.domain.entity.KillSwitchState

/** DB 쪽 비상 정지 상태를 읽은 결과. */
sealed interface StoredKillState {
    data class Value(
        val state: KillSwitchState,
    ) : StoredKillState

    /** 줄이 없다. 처음 한 번 채워 두는 줄이라서 없으면 이상한 상태이고 정지로 본다. */
    data object Missing : StoredKillState

    data object Unreadable : StoredKillState
}
