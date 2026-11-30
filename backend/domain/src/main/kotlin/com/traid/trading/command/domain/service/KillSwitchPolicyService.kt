package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.repository.StoredKillState
import com.traid.trading.command.domain.vo.DisplayedKill
import com.traid.trading.command.domain.vo.EngineKillReport
import com.traid.trading.command.domain.vo.KillLevel
import java.time.Duration
import java.time.Instant

/**
 * 두 경로(DB 상태, 정지 파일)를 합치는 규칙. 순수 함수다. 읽는 일은 infra가 한다.
 * - 정지 파일이 있으면 HALT, 파일이 있는지 알 수 없으면 HALT.
 * - DB 줄이 없거나 읽을 수 없으면 HALT. 있으면 그 단계(PAUSE_ENTRIES 또는 HALT)를 따른다.
 * - 더 센 단계가 이기고, 같은 단계면 사유와 경로를 모두 남긴다. 어느 경로도 정지를 말하지 않으면 NONE이다.
 */
object KillSwitchPolicyService {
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
