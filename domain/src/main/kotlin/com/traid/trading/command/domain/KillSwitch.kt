package com.traid.trading.command.domain

import java.time.Instant

/**
 * 비상 정지 단계 (ADR-0018).
 * PAUSE_ENTRIES(신규 매수 중지): 새 매수를 막고 살아 있는 진입 주문을 취소한다. 청산과 보호 주문은 계속 돈다.
 * HALT(전체 정지): 보호 주문을 포함해 살아 있는 주문을 모두 취소하고 아무 주문도 내지 않는다. 보유 종목은 그대로 둔다.
 */
enum class KillLevel { NONE, PAUSE_ENTRIES, HALT }

data class KillSwitchState(
    val level: KillLevel = KillLevel.NONE,
    val reason: String? = null,
    val since: Instant? = null,
    /** 정지를 낸 경로: "db", "file", "unreadable". 정지가 아니면 null. */
    val source: String? = null,
) {
    /** 호환용: true면 전체 정지(HALT). */
    constructor(stopped: Boolean, reason: String? = null, since: Instant? = null, source: String? = null) :
        this(if (stopped) KillLevel.HALT else KillLevel.NONE, reason, since, source)

    val stopped: Boolean get() = level != KillLevel.NONE
}

/** DB 쪽 비상 정지 상태를 읽은 결과. */
sealed interface StoredKillState {
    data class Value(
        val state: KillSwitchState,
    ) : StoredKillState

    /** 줄이 없다. 처음 한 번 채워 두는 줄이라서 없으면 이상한 상태이고 정지로 본다. */
    data object Missing : StoredKillState

    data object Unreadable : StoredKillState
}

/**
 * 두 경로(DB 상태, 정지 파일)를 합치는 규칙. 순수 함수다. 읽는 일은 infra가 한다.
 * - 정지 파일이 있으면 HALT, 파일이 있는지 알 수 없으면 HALT.
 * - DB 줄이 없거나 읽을 수 없으면 HALT. 있으면 그 단계(PAUSE_ENTRIES 또는 HALT)를 따른다.
 * - 더 센 단계가 이기고, 같은 단계면 사유와 경로를 모두 남긴다. 어느 경로도 정지를 말하지 않으면 NONE이다.
 */
object KillSwitchPolicy {
    fun merge(
        fileExists: Boolean?,
        stopFileDescription: String,
        stored: StoredKillState,
        now: Instant,
        /** DB에 아직 쓰지 못한 전체 정지(메모리에만 있다). 있으면 어떤 경로보다 먼저 따른다. */
        pending: KillSwitchState? = null,
    ): KillSwitchState {
        val candidates = mutableListOf<KillSwitchState>()
        pending?.let { if (it.level != KillLevel.NONE) candidates += it.copy(source = "memory") }
        if (fileExists ==
            null
        ) {
            candidates += KillSwitchState(KillLevel.HALT, "stop file unreadable: $stopFileDescription", now, "unreadable")
        }
        if (fileExists == true) candidates += KillSwitchState(KillLevel.HALT, "stop file present: $stopFileDescription", now, "file")
        when (stored) {
            StoredKillState.Unreadable ->
                candidates += KillSwitchState(KillLevel.HALT, "kill switch state in the database is unreadable", now, "unreadable")
            StoredKillState.Missing ->
                candidates += KillSwitchState(KillLevel.HALT, "kill switch row is missing in the database", now, "unreadable")
            is StoredKillState.Value ->
                if (stored.state.level != KillLevel.NONE) candidates += stored.state.copy(source = "db")
        }
        val strongest = candidates.maxByOrNull { it.level.ordinal } ?: return KillSwitchState(KillLevel.NONE)
        val same = candidates.filter { it.level == strongest.level }
        return strongest.copy(
            source = same.mapNotNull { it.source }.distinct().joinToString("+"),
            reason = same.mapNotNull { it.reason }.joinToString("; "),
        )
    }
}
