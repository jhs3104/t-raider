package com.traid.trading.infra.adapter

import com.traid.trading.command.application.KillSwitch
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.PendingHalt
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.repository.StoredKillState
import com.traid.trading.command.domain.service.KillSwitchPolicyService
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock

/**
 * 정지 파일. 파일이 있으면 전체 정지(HALT)다. app이나 DB가 죽어 있어도 쓸 수 있는 엔진 로컬 경로다.
 * 파일 내용은 보지 않는다(비어 있어도 된다). 있는지 없는지 확실히 알 수 없으면 null이고 읽는 쪽이 정지로 본다.
 */
class StopFile(
    val path: Path,
    private val probe: (Path) -> Boolean? = ::defaultProbe,
) {
    /** true: 파일이 있다. false: 확실히 없다. null: 알 수 없다(권한 문제 등). */
    fun exists(): Boolean? = runCatching { probe(path) }.getOrNull()

    fun create() {
        path.parent?.let { Files.createDirectories(it) }
        if (!Files.exists(path)) Files.createFile(path)
    }

    fun remove() {
        Files.deleteIfExists(path)
    }

    companion object {
        /** `${user.home}/.t-raider/STOP`. app, engine, 스크립트가 모두 같은 기본값을 쓴다. */
        fun defaultPath(): Path = Path.of(System.getProperty("user.home"), ".t-raider", "STOP")

        /** 설정값에서 경로를 정한다. 비어 있으면 기본값이고, 앞의 `~`는 홈 디렉터리로 바꾼다(스크립트와 같다). */
        fun resolve(configured: String?): Path {
            val value = configured?.trim().orEmpty()
            val home = System.getProperty("user.home")
            return when {
                value.isEmpty() -> defaultPath()
                value == "~" -> Path.of(home)
                value.startsWith("~/") || value.startsWith("~\\") -> Path.of(home, value.substring(2))
                else -> Path.of(value)
            }
        }

        private fun defaultProbe(path: Path): Boolean? {
            val present = Files.exists(path)
            val absent = Files.notExists(path)
            return if (present) {
                true
            } else if (absent) {
                false
            } else {
                null
            }
        }
    }
}

/** DB에 쓰지 못한 전체 정지. 쓰기에 성공하면 비운다. */
class PendingKillState : PendingHalt {
    @Volatile override var state: KillSwitchState? = null
}

/**
 * 비상 정지 읽기. 읽는 일(DB 줄, 정지 파일)만 하고, 합치는 규칙은 도메인의 [KillSwitchPolicyService]가 정한다:
 * 더 센 단계가 이기고, 읽을 수 없거나 DB 줄이 없으면 전체 정지(HALT)다.
 */
class CompositeKillSwitch(
    private val store: KillSwitchStore,
    private val stopFile: StopFile,
    private val clock: Clock,
    private val pending: PendingKillState = PendingKillState(),
) : KillSwitch {
    override fun state(): KillSwitchState {
        val stored =
            try {
                store.read()?.let { StoredKillState.Value(it) } ?: StoredKillState.Missing
            } catch (e: Exception) {
                StoredKillState.Unreadable
            }
        return KillSwitchPolicyService.merge(stopFile.exists(), stopFile.path.toString(), stored, clock.instant(), pending.state)
    }
}
