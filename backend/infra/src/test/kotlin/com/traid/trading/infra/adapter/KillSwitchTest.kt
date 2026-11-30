package com.traid.trading.infra.adapter

import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.vo.KillLevel
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KillSwitchTest {
    @TempDir lateinit var dir: Path

    private val clock = Clock.fixed(Instant.parse("2026-11-19T01:00:00Z"), ZoneOffset.UTC)

    private class MemStore(
        var state: KillSwitchState? = KillSwitchState(KillLevel.NONE),
        var broken: Boolean = false,
    ) : KillSwitchStore {
        override fun read(): KillSwitchState? = if (broken) error("db down") else state

        override fun write(
            state: KillSwitchState,
            by: String,
            at: Instant,
        ) {
            this.state = state
        }

        override fun writeIfUnchanged(
            expected: KillSwitchState?,
            state: KillSwitchState,
            by: String,
            at: Instant,
        ): Boolean = false
    }

    private fun switch(
        store: MemStore = MemStore(),
        file: StopFile = StopFile(dir.resolve("STOP")),
    ) = CompositeKillSwitch(store, file, clock) to file

    @Test
    fun runningWhenNeitherSaysStop() {
        val (ks, _) = switch()
        assertEquals(KillLevel.NONE, ks.state().level)
        assertEquals(false, ks.state().stopped)
    }

    @Test
    fun aMissingDatabaseRowCountsAsHalt() {
        val (ks, _) = switch(MemStore(state = null))
        val s = ks.state()
        assertEquals(KillLevel.HALT, s.level)
        assertEquals("unreadable", s.source)
        assertTrue(s.reason!!.contains("missing"))
    }

    @Test
    fun theStopFileMeansHaltEvenWhenTheDatabaseIsDown() {
        val store = MemStore(broken = true)
        val (ks, file) = switch(store)
        file.create()
        val s = ks.state()
        assertEquals(KillLevel.HALT, s.level)
        assertTrue(s.source!!.contains("file"))
        file.remove()
        // 파일이 없어도 DB를 읽지 못하면 정지다.
        assertEquals(KillLevel.HALT, ks.state().level)
        assertEquals("unreadable", ks.state().source)
    }

    @Test
    fun theDatabaseStateCanBeEitherLevelAndReportsItsSource() {
        val store = MemStore(KillSwitchState(KillLevel.PAUSE_ENTRIES, "drill", clock.instant(), "db"))
        val (ks, file) = switch(store)
        assertEquals(KillLevel.PAUSE_ENTRIES, ks.state().level)
        assertEquals("db", ks.state().source)
        store.state = KillSwitchState(KillLevel.HALT, "stop", clock.instant(), "db")
        assertEquals(KillLevel.HALT, ks.state().level)
        store.state = KillSwitchState(KillLevel.NONE)
        assertEquals(KillLevel.NONE, ks.state().level)
        // 파일은 DB가 풀려 있어도 이긴다.
        file.create()
        assertEquals(KillLevel.HALT, ks.state().level)
    }

    @Test
    fun theStrongerLevelWinsWhenBothPathsSayStop() {
        val store = MemStore(KillSwitchState(KillLevel.PAUSE_ENTRIES, "pause", clock.instant(), "db"))
        val (ks, file) = switch(store)
        file.create()
        val s = ks.state()
        assertEquals(KillLevel.HALT, s.level)
        assertEquals("file", s.source)
    }

    @Test
    fun anUnreadableStopFileCountsAsHalt() {
        val unreadable = StopFile(dir.resolve("STOP")) { null }
        val (ks, _) = switch(file = unreadable)
        val s = ks.state()
        assertEquals(KillLevel.HALT, s.level)
        assertEquals("unreadable", s.source)
    }

    @Test
    fun stopAndResumeScriptsAreJustCreatingAndRemovingTheFile() {
        val file = StopFile(dir.resolve("nested").resolve("STOP"))
        assertEquals(false, file.exists())
        file.create()
        assertEquals(true, file.exists())
        file.remove()
        assertEquals(false, file.exists())
    }
}
