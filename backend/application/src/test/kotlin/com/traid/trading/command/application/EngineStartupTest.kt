package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.ThresholdSample
import com.traid.trading.command.domain.vo.TradingMode
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EngineStartupTest {
    private class MemKill : KillSwitchStore {
        var state: KillSwitchState? = KillSwitchState()
        var writeFails = false
        val writes = mutableListOf<Pair<KillSwitchState, String>>()

        var beforeCas: (() -> Unit)? = null

        override fun read(): KillSwitchState? = state

        override fun writeIfUnchanged(
            expected: KillSwitchState?,
            state: KillSwitchState,
            by: String,
            at: Instant,
        ): Boolean {
            check(!writeFails) { "db down" }
            beforeCas?.invoke()
            val now = this.state
            if (now?.level != expected?.level || now?.since != expected?.since) return false
            write(state, by, at)
            return true
        }

        override fun write(
            state: KillSwitchState,
            by: String,
            at: Instant,
        ) {
            check(!writeFails) { "db down" }
            writes += state to by
            this.state = state.copy(since = at)
        }
    }

    private class Marker(
        var fails: Boolean = false,
    ) : HaltMarker {
        var created = 0

        override fun create() {
            check(!fails) { "read-only file system" }
            created++
        }
    }

    private class Pending : PendingHalt {
        override var state: KillSwitchState? = null
    }

    private class Heartbeats : EngineHeartbeatStore {
        var fails = false
        var last: EngineRuntime? = null

        override fun heartbeat(
            mode: TradingMode,
            at: Instant,
            runtime: EngineRuntime,
        ) {
            check(!fails) { "db down" }
            last = runtime
        }
    }

    private class Status(
        private val inner: EngineStatusStore,
    ) : EngineStatusStore by inner {
        var fails = false

        override fun save(status: EngineStatus) {
            check(!fails) { "db down" }
            inner.save(status)
        }
    }

    private val rig = Rig()
    private val kill = MemKill()
    private val marker = Marker()
    private val pending = Pending()
    private val beats = Heartbeats()
    private val status = Status(rig.store.status)
    private var reading: ThresholdRead = known("0.6")
    private val effective = KillSwitch { kill.state ?: KillSwitchState(KillLevel.HALT, "missing", null, "unreadable") }

    private fun startup() =
        EngineStartup(
            ReconcileOnStartup(rig.paper, rig.store.orders, rig.store.positions),
            kill,
            effective,
            marker,
            pending,
            status,
            beats,
            { reading },
            rig.rules,
            "v1",
            "hash",
            object : EngineInputsProbe {
                override fun tossConfigured() = true

                override fun inputTimes(now: Instant) = InputTimes(now, now.minus(java.time.Duration.ofDays(2)), null)
            },
            TradingMode.PAPER,
            rig.clock,
        )

    private fun known(v: String) = ThresholdRead.Samples(ThresholdSample(bd(v), rig.clock.now), null)

    private fun mismatch(count: Int = 1) {
        repeat(count) { i ->
            rig.store.positions.save(
                Position(Symbol("00${i}000"), Market.KR, 3, bd("100"), bd("0"), Instant.EPOCH, "r", OrderId("e$i")),
            )
        }
    }

    @Test
    fun aCleanStartDoesNotHaltAndWritesAHeartbeat() {
        val s = startup()
        assertTrue(s.start().clean)
        assertEquals(0, kill.writes.size)
        assertEquals(0, marker.created)
        assertNotNull(beats.last)
        assertNull(s.blockedReason())
    }

    @Test
    fun aMismatchWritesHaltToTheDatabaseAndKeepsTheAlertUntilTheUserResumes() {
        mismatch()
        val s = startup()
        s.start()
        assertEquals(KillLevel.HALT, kill.state!!.level)
        assertEquals("engine", kill.writes.single().second)
        assertEquals(0, marker.created) // DB가 되므로 정지 파일은 만들지 않는다
        assertTrue(s.alerts().single().contains("startup reconcile mismatch"))
        // 순환이 상태를 다시 써도 알림은 해결될 때까지 남는다.
        assertTrue(s.alerts().isNotEmpty())
        // 사용자가 확인하고 해제하면 알림이 사라진다.
        kill.state = KillSwitchState()
        assertTrue(s.alerts().isEmpty())
    }

    @Test
    fun ifTheDatabaseWriteFailsTheStopFileIsCreatedBeforeStartReturns() {
        mismatch()
        kill.writeFails = true
        val s = startup()
        s.start()
        assertEquals(1, marker.created)
        assertNotNull(pending.state)
        assertTrue(beats.last!!.entriesDisabledReason!!.contains("stop file"))
    }

    @Test
    fun ifNeitherTheDatabaseNorTheStopFileCanBeWrittenStartupFails() {
        mismatch()
        kill.writeFails = true
        marker.fails = true
        assertFailsWith<StartupAbortedException> { startup().start() }
    }

    @Test
    fun theRetryNeverOverwritesWhatTheUserSetMeanwhile() {
        mismatch()
        kill.writeFails = true
        val s = startup()
        s.start()
        // DB가 돌아왔고 그 사이 사용자가 자기 이유로 일시 중지를 걸었다.
        kill.writeFails = false
        kill.state = KillSwitchState(KillLevel.PAUSE_ENTRIES, "my own reason", rig.clock.instant().plusSeconds(5), "db")
        s.tick()
        assertEquals("my own reason", kill.state!!.reason)
        assertEquals(KillLevel.PAUSE_ENTRIES, kill.state!!.level)
        assertTrue(kill.writes.isEmpty())
        assertNull(pending.state) // 다시 쓰지 않는다. 정지 파일이 정지를 지킨다
    }

    @Test
    fun theRetryWritesHaltWhenTheUserHasNotTouchedTheState() {
        mismatch()
        kill.writeFails = true
        val s = startup()
        s.start()
        kill.writeFails = false
        s.tick()
        assertEquals(KillLevel.HALT, kill.state!!.level)
        assertNull(pending.state)
    }

    @Test
    fun aRaisedThresholdNeverStopsTheEngineItOnlyDisablesEntriesWithTheReason() {
        reading = known("0.9")
        val s = startup()
        s.start() // 예외 없음
        val reason = s.blockedReason()!!
        assertTrue(reason.contains("withhold threshold"))
        assertTrue(beats.last!!.entriesDisabledReason!!.contains("withhold threshold"))
        // 실행 중에 기준값이 내려가면 다시 열린다.
        reading = known("0.8")
        s.tick()
        assertNull(s.blockedReason())
        reading = known("0.95")
        s.tick()
        assertNotNull(s.blockedReason())
    }

    @Test
    fun aThresholdReadErrorIsReportedSeparatelyAndDisablesEntriesButAnUnknownThresholdDoesNot() {
        reading = ThresholdRead.Failed("db down")
        val s = startup()
        s.start()
        assertTrue(s.blockedReason()!!.contains("could not be read"))
        reading = ThresholdRead.Samples(null, null)
        s.tick()
        assertNull(s.blockedReason())
        s.heartbeat()
        assertTrue(beats.last!!.entriesDisabledReason!!.contains("unknown"))
    }

    @Test
    fun failingStatusAndHeartbeatWritesDoNotFailTheStartAndALongReasonIsTruncated() {
        mismatch(40)
        status.fails = true
        beats.fails = true
        val s = startup()
        val report = s.start() // 예외 없음
        assertEquals(40, report.mismatches.size)
        assertTrue(kill.state!!.reason!!.length <= 500)
        assertEquals(KillLevel.HALT, kill.state!!.level)
        beats.fails = false
        s.heartbeat()
        assertTrue(beats.last!!.entriesDisabledReason == null || beats.last!!.entriesDisabledReason!!.length <= 500)
    }

    @Test
    fun aPreExistingPauseIsRaisedToHaltByTheRetryButAChangeBetweenReadAndWriteIsNotOverwritten() {
        mismatch()
        kill.writeFails = true
        kill.state = KillSwitchState(KillLevel.PAUSE_ENTRIES, "old pause", rig.clock.now.minusSeconds(3600), "db")
        val s = startup()
        s.start()
        kill.writeFails = false
        // 읽은 뒤 쓰기 전에 사용자가 바꿨다: 쓰지 않는다.
        kill.beforeCas = { kill.state = KillSwitchState(KillLevel.NONE, null, rig.clock.now.plusSeconds(1), null) }
        s.tick()
        assertEquals(KillLevel.NONE, kill.state!!.level)
        assertNotNull(pending.state) // 다음 순환에 다시 읽는다
        // 다음 순환: 사용자가 시작 뒤에 바꾼 줄이므로 포기한다.
        kill.beforeCas = null
        s.tick()
        assertNull(pending.state)
        assertEquals(KillLevel.NONE, kill.state!!.level)

        // 시작 전부터 있던 PAUSE는 HALT로 올린다.
        val other = startup()
        kill.state = KillSwitchState(KillLevel.PAUSE_ENTRIES, "old pause", rig.clock.now.minusSeconds(3600), "db")
        kill.writeFails = true
        other.start()
        kill.writeFails = false
        other.tick()
        assertEquals(KillLevel.HALT, kill.state!!.level)
    }

    @Test
    fun stalenessIsDecidedByTheStartupServiceFromTheProbesTimestamps() {
        val s = startup()
        s.start()
        assertEquals(mapOf("quotes" to false, "judgments" to true, "indicators" to true), beats.last!!.staleInputs)
    }
}
