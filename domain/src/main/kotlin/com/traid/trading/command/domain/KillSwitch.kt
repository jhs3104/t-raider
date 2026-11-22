package com.traid.trading.command.domain

import java.time.Duration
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

    /**
     * 화면에 보일 정지 단계. [requested]는 앱이 읽은 요청(DB와 정지 파일을 합친 값, 못 읽으면 null)이다.
     * 엔진이 보고한 값은 셋을 모두 만족할 때만 따른다: 최근 순환(maxAge 안)이고, 마지막 DB 변경([requestedChangedAt])보다 나중이며,
     * 요청보다 세다. 그래서 RESUME 뒤에 엔진의 옛 줄이 정지를 되살리지 못하고, 죽은 엔진이나 재시작한 엔진의 옛 줄도 따르지 않는다.
     */
    fun displayed(
        requested: KillSwitchState?,
        requestedChangedAt: Instant?,
        engine: EngineKillReport?,
        now: Instant,
        maxAge: Duration,
    ): DisplayedKill {
        val req = requested ?: KillSwitchState(KillLevel.HALT, "kill switch unreadable", null, "unreadable")
        val fresh =
            engine?.takeIf { e ->
                e.lastCycleAt != null &&
                    Duration.between(e.lastCycleAt, now) <= maxAge &&
                    (requestedChangedAt == null || e.lastCycleAt.isAfter(requestedChangedAt))
            }
        val follow = fresh?.takeIf { it.state.level.ordinal > req.level.ordinal }
        val shown = if (follow != null) follow.state.copy(source = "engine(${follow.state.source})") else req
        return DisplayedKill(shown.level, shown.source, shown.reason, req.level, fresh?.state?.level)
    }
}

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
