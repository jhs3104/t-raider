package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.repository.StoredKillState
import com.traid.trading.command.domain.vo.DisplayedKill
import com.traid.trading.command.domain.vo.EngineKillReport
import com.traid.trading.command.domain.vo.KillLevel
import java.time.Duration
import java.time.Instant

/** DB 상태와 정지 파일을 합친다. 파일이나 DB 줄을 읽을 수 없으면 HALT이고(fail closed), 더 센 단계가 이긴다. */
object KillSwitchPolicyService {
    fun merge(
        fileExists: Boolean?,
        stopFileDescription: String,
        stored: StoredKillState,
        now: Instant,
        /** DB에 아직 쓰지 못한 전체 정지. 있으면 어떤 경로보다 먼저 따른다. */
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

    /** 엔진이 보고한 단계는 최근 순환이고, 마지막 DB 변경보다 나중이고, 요청보다 셀 때만 따른다. RESUME 뒤에 엔진의 옛 줄이 정지를 되살리지 못하게 한다. */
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
