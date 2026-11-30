package com.traid.trading.command.application

import com.traid.trading.command.domain.entity.KillSwitchState
import com.traid.trading.command.domain.service.RuleSetValidatorService
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.ThresholdSample
import com.traid.trading.command.domain.vo.TradingMode
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant

/** 주 판정자의 판단 보류 기준값을 읽은 결과. 못 읽은 것과 아직 없는 것을 구별한다. */
sealed interface ThresholdReading {
    data class Known(
        val value: BigDecimal,
    ) : ThresholdReading

    /** 읽는 데는 성공했지만 app이 남긴 값도 저장된 판정도 없다. */
    data object Unknown : ThresholdReading

    /** 읽지 못했다(DB 오류 등). */
    data class Failed(
        val cause: String,
    ) : ThresholdReading
}

/** 기준값 출처가 읽은 두 값. 어느 쪽을 따를지는 도메인([ThresholdSample.newest])이 정한다. 읽지 못한 것과 값이 없는 것은 다르다. */
sealed interface ThresholdRead {
    data class Samples(
        /** app이 남긴 값(갱신 시각). */
        val published: ThresholdSample?,
        /** 그 모델의 가장 최근 판정에 저장된 값(판정 시각). */
        val latestJudged: ThresholdSample?,
    ) : ThresholdRead

    data class Failed(
        val cause: String,
    ) : ThresholdRead
}

fun interface ThresholdSource {
    fun read(modelId: String): ThresholdRead
}

/** 신규 진입을 막을 이유. null이면 열려 있다. 청산과 보호 주문에는 영향이 없다. */
fun interface EntryGate {
    fun blockedReason(): String?

    companion object {
        val OPEN = EntryGate { null }
    }
}

/** DB 대신 파일로 남기는 전체 정지의 영속 표지(정지 파일). 만들지 못하면 예외. */
fun interface HaltMarker {
    fun create()
}

/** DB에 아직 쓰지 못한 시작 시 전체 정지. 쓰기에 성공하거나 포기하면 비운다. */
interface PendingHalt {
    var state: KillSwitchState?
}

/** 심장박동에 함께 쓰는 실행 정보. */
data class EngineRuntime(
    val rulesVersion: String?,
    val rulesHash: String?,
    val tossConfigured: Boolean?,
    val entriesDisabledReason: String?,
    val staleInputs: Map<String, Boolean>,
)

interface EngineHeartbeatStore {
    fun heartbeat(
        mode: TradingMode,
        at: Instant,
        runtime: EngineRuntime,
    )
}

/** 입력마다 마지막으로 받은 시각. 없으면 null. 낡았는지는 [EngineStartup]이 규칙의 기준 시간으로 판단한다. */
data class InputTimes(
    val quotesAt: Instant?,
    val judgmentsAt: Instant?,
    val indicatorsAt: Instant?,
)

/** 시세와 입력의 상태를 엔진 밖에서 알려 주는 포트. 시각만 돌려주고 판단하지 않는다. */
interface EngineInputsProbe {
    fun tossConfigured(): Boolean

    fun inputTimes(now: Instant): InputTimes
}

/** 전체 정지를 어디에도 남기지 못했다. 이 상태로 순환을 돌리면 안 되므로 엔진이 시작하지 않는다. */
class StartupAbortedException(
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

/**
 * 엔진을 시작할 때의 정책 (ADR-0018 보강 4).
 * - 대사에 차이가 있으면 전체 정지(HALT)로 시작한다. DB에 쓰고, 못 쓰면 정지 파일을 만든다. 둘 다 못 하면 시작하지 않는다.
 *   이 일은 어떤 순환이 상태를 바꾸기 전에 끝난다.
 * - 규칙의 진입 확률이 주 판정자의 판단 보류 기준값보다 낮으면 시작을 막지 않고 신규 진입만 끈다. 청산·보호 주문·심장박동은 계속 돈다.
 *   기준값은 시작할 때와 실행 중에 계속 다시 읽는다.
 * - 상태와 심장박동 쓰기는 실패해도 시작을 막지 않는다.
 * 순환은 [EntryGate]로 진입이 열려 있는지 묻는다.
 */
class EngineStartup(
    private val reconcile: ReconcileOnStartup,
    private val killStore: KillSwitchStore,
    private val killSwitch: KillSwitch,
    private val haltMarker: HaltMarker,
    private val pending: PendingHalt,
    private val statusStore: EngineStatusStore,
    private val heartbeats: EngineHeartbeatStore,
    private val thresholds: ThresholdSource,
    private val rules: RuleSet,
    private val rulesVersion: String,
    private val rulesHash: String,
    private val inputs: EngineInputsProbe,
    private val mode: TradingMode,
    private val clock: Clock,
) : EntryGate {
    private val log = LoggerFactory.getLogger(EngineStartup::class.java)

    @Volatile private var thresholdBlock: String? = null

    @Volatile private var thresholdNote: String? = null

    @Volatile private var startupAlert: String? = null

    @Volatile private var haltAttemptedAt: Instant? = null

    /** 대사를 하고 차이가 있으면 전체 정지를 영속시킨 뒤 기준값 확인과 첫 심장박동을 한다. 전체 정지를 남기지 못하면 예외다. */
    fun start(): ReconciliationReport {
        val report = reconcile.run()
        if (report.clean) {
            log.info("startup reconcile: clean")
        } else {
            val detail = report.mismatches.joinToString("; ")
            log.warn("startup reconcile: {} mismatch(es): {}", report.mismatches.size, detail)
            val now = clock.instant()
            val reason = "startup reconcile found ${report.mismatches.size} mismatch(es); check them, then RESUME with confirm: $detail"
            val halt = KillSwitchState(KillLevel.HALT, reason.take(MAX_REASON), now, "db")
            haltAttemptedAt = now
            makeHaltDurable(halt)
            startupAlert = "startup reconcile mismatch: ${detail.take(MAX_ALERT_DETAIL)}"
            runCatching {
                statusStore.save(EngineStatus(mode, halt, now, "startup reconcile mismatch: HALT", alerts = alerts()))
            }.onFailure { log.error("could not save the startup status: {}", it.javaClass.simpleName) }
        }
        refreshThreshold()
        heartbeat()
        return report
    }

    /** DB에 쓰고, 못 쓰면 정지 파일을 만든다. 둘 다 못 하면 시작하지 않는다. */
    private fun makeHaltDurable(halt: KillSwitchState) {
        val written = runCatching { killStore.write(halt, "engine", clock.instant()) }
        if (written.isSuccess) return
        log.error("could not write the HALT state to the database: {}", written.exceptionOrNull()?.javaClass?.simpleName)
        pending.state = halt
        try {
            haltMarker.create()
        } catch (e: Exception) {
            throw StartupAbortedException(
                "Engine refuses to start: the startup HALT could be written neither to the database nor as a stop file",
                e,
            )
        }
        log.error("startup HALT was made durable as a stop file; remove it after checking the mismatches")
    }

    /** 순환마다 부른다: 못 쓴 HALT를 다시 쓰고 기준값을 다시 읽는다. */
    fun tick() {
        runCatching { retryPendingHalt() }.onFailure { log.error("retrying the startup HALT failed: {}", it.javaClass.simpleName) }
        refreshThreshold()
    }

    /**
     * 사용자의 상태를 덮어쓰지 않는다. 지금 DB가 이미 전체 정지(HALT)이거나 시작 시도 뒤에 바뀌었으면(사용자가 만졌다) 쓰지 않고 포기한다.
     * 포기해도 정지 파일이 정지를 지킨다. 시작 전부터 있던 신규 매수 중지(PAUSE_ENTRIES)는 HALT로 올린다.
     * 쓰기는 비교 후 교체다: 읽은 뒤 바뀌었으면 쓰지 않고 다음 순환에 다시 읽는다.
     */
    private fun retryPendingHalt() {
        val halt = pending.state ?: return
        val current = runCatching { killStore.read() }.getOrElse { return } // 아직 DB를 못 읽는다. 계속 시도한다.
        val touched = current?.since?.let { it.isAfter(haltAttemptedAt ?: Instant.MIN) } == true
        if (current != null && (current.level == KillLevel.HALT || touched)) {
            pending.state = null
            log.warn("not rewriting the startup HALT: the database state is {} (changed by someone else)", current.level)
            return
        }
        runCatching { killStore.writeIfUnchanged(current, halt.copy(source = "db"), "engine", clock.instant()) }
            .onSuccess { written ->
                if (written) pending.state = null else log.warn("the kill switch changed while retrying; will read it again")
            }.onFailure { log.error("could not write the HALT state (stop file holds it, retrying): {}", it.javaClass.simpleName) }
    }

    private fun refreshThreshold() {
        val read =
            runCatching { thresholds.read(rules.primaryModel) }
                .getOrElse { ThresholdRead.Failed(it.javaClass.simpleName) }
        val reading =
            when (read) {
                is ThresholdRead.Failed -> ThresholdReading.Failed(read.cause)
                is ThresholdRead.Samples ->
                    ThresholdSample.newest(read.published, read.latestJudged)?.let { ThresholdReading.Known(it.value) }
                        ?: ThresholdReading.Unknown
            }
        when (reading) {
            is ThresholdReading.Known -> {
                thresholdBlock = RuleSetValidatorService.thresholdProblem(rules, reading.value)?.let { "entries disabled: $it" }
                thresholdNote = null
            }
            ThresholdReading.Unknown -> {
                thresholdBlock = null
                thresholdNote =
                    "primary model threshold unknown (the app has not recorded one): only judgments with a stored withheld flag can be traded, exits still run"
            }
            is ThresholdReading.Failed -> {
                thresholdBlock = "entries disabled: the withhold threshold of ${rules.primaryModel} could not be read (${reading.cause})"
                thresholdNote = null
            }
        }
        thresholdBlock?.let { if (it != lastLogged) log.warn(it) }
        lastLogged = thresholdBlock
    }

    @Volatile private var lastLogged: String? = null

    override fun blockedReason(): String? = thresholdBlock

    /** 사람이 봐야 하는 일. 시작할 때의 대사 차이는 사용자가 확인하고 해제(전체 정지가 NONE)할 때까지 남는다. */
    fun alerts(): List<String> {
        val out = mutableListOf<String>()
        startupAlert?.let {
            val level = runCatching { killSwitch.state().level }.getOrDefault(KillLevel.HALT)
            if (level == KillLevel.NONE) startupAlert = null else out += it
        }
        thresholdBlock?.let { out += it }
        return out
    }

    /** 심장박동을 쓴다. 실패해도 예외를 내지 않는다. */
    fun heartbeat() {
        runCatching {
            val now = clock.instant()
            val tossOn = inputs.tossConfigured()
            heartbeats.heartbeat(
                mode,
                now,
                EngineRuntime(
                    rulesVersion = rulesVersion,
                    rulesHash = rulesHash,
                    tossConfigured = tossOn,
                    entriesDisabledReason = entriesDisabledReason(tossOn)?.take(MAX_REASON),
                    staleInputs = staleFlags(inputs.inputTimes(now), now),
                ),
            )
        }.onFailure { log.error("heartbeat failed: {}", it.javaClass.simpleName) }
    }

    private fun staleFlags(
        times: InputTimes,
        now: Instant,
    ): Map<String, Boolean> {
        fun stale(
            at: Instant?,
            limit: java.time.Duration,
        ) = at == null || java.time.Duration.between(at, now) > limit
        return linkedMapOf(
            "quotes" to stale(times.quotesAt, rules.staleness),
            "judgments" to stale(times.judgmentsAt, rules.staleness),
            "indicators" to stale(times.indicatorsAt, rules.indicatorStaleness),
        )
    }

    private fun entriesDisabledReason(tossOn: Boolean): String? {
        val reasons = mutableListOf<String>()
        if (!tossOn) reasons += "Toss credentials are not configured: no quotes, so no entries are placed"
        thresholdBlock?.let { reasons += it }
        thresholdNote?.let { reasons += it }
        if (pending.state != null) {
            reasons +=
                "startup HALT could not be written to the database yet; a stop file holds it " +
                "(remove the file, then RESUME if still stopped)"
        }
        return reasons.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private companion object {
        const val MAX_REASON = 500
        const val MAX_ALERT_DETAIL = 600
    }
}
