package com.traid.trading.infra

import com.traid.trading.command.application.KillLevel
import com.traid.trading.command.application.KillSwitch
import com.traid.trading.command.application.KillSwitchState
import com.traid.trading.command.application.KillSwitchStore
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
        /** `${user.home}/.t-raider/STOP` */
        fun defaultPath(): Path = Path.of(System.getProperty("user.home"), ".t-raider", "STOP")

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

/**
 * 비상 정지 읽기. DB 상태(PAUSE_ENTRIES 또는 HALT)와 정지 파일(HALT) 중 더 센 쪽이 이긴다.
 * 어느 쪽이든 읽을 수 없으면 전체 정지(HALT)다.
 */
class CompositeKillSwitch(
    private val store: KillSwitchStore,
    private val stopFile: StopFile,
    private val clock: Clock,
) : KillSwitch {
    override fun state(): KillSwitchState {
        val now = clock.instant()
        val file = stopFile.exists()
        val db = runCatching { store.read() }
        val candidates = mutableListOf<KillSwitchState>()
        if (file == null) candidates += KillSwitchState(KillLevel.HALT, "stop file unreadable: ${stopFile.path}", now, "unreadable")
        if (file == true) candidates += KillSwitchState(KillLevel.HALT, "stop file present: ${stopFile.path}", now, "file")
        if (db.isFailure) {
            candidates += KillSwitchState(KillLevel.HALT, "kill switch state in the database is unreadable", now, "unreadable")
        } else {
            db.getOrNull()?.let { if (it.level != KillLevel.NONE) candidates += it.copy(source = "db") }
        }
        // 가장 센 단계. 같으면 파일, DB, 읽을 수 없음 순으로 사유를 앞세운다(어느 경로인지 항상 보인다).
        val strongest = candidates.maxByOrNull { it.level.ordinal } ?: return KillSwitchState(KillLevel.NONE)
        val sources = candidates.filter { it.level == strongest.level }
        return strongest.copy(
            source =
                sources
                    .mapNotNull {
                        it.source
                    }.distinct()
                    .joinToString("+"),
            reason = sources.mapNotNull { it.reason }.joinToString("; "),
        )
    }
}
