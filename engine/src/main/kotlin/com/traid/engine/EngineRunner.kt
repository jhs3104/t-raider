package com.traid.engine

import com.traid.trading.command.application.EngineStatus
import com.traid.trading.command.application.KillSwitchStore
import com.traid.trading.command.application.ReconcileOnStartup
import com.traid.trading.command.application.ReconciliationReport
import com.traid.trading.command.application.RunTradingCycle
import com.traid.trading.command.domain.KillLevel
import com.traid.trading.command.domain.KillSwitchState
import com.traid.trading.command.domain.TradingMode
import com.traid.trading.infra.PendingKillState
import com.traid.trading.infra.TossQuoteSource
import com.traid.trading.infra.persistence.EngineRuntime
import com.traid.trading.infra.persistence.JdbcEngineStatusStore
import com.traid.trading.infra.rules.LoadedRules
import com.traid.trading.infra.rules.TradingRulesLoader
import com.traid.trading.infra.views.ViewJudgmentSource
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.DisposableBean
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 시작할 때 보유 종목·미체결 주문을 증권사(모의)와 맞춰 보고 심장박동을 쓴 뒤, 고정 지연으로 순환을 돈다.
 * 순환 하나가 실패해도 기록하고 다음 순환으로 이어 간다. 순환마다 심장박동을 쓴다.
 * 토스 키가 없으면 엔진은 뜨지만 시세가 없어서 진입 주문을 내지 않고, 상태에 그 이유가 남는다.
 */
class EngineRunner(
    private val cycle: RunTradingCycle,
    private val reconcile: ReconcileOnStartup,
    private val status: JdbcEngineStatusStore,
    private val killSwitchStore: KillSwitchStore,
    private val pending: PendingKillState,
    private val quotes: TossQuoteSource,
    private val judgments: ViewJudgmentSource,
    private val rules: LoadedRules,
    private val mode: TradingMode,
    private val clock: Clock,
    private val delay: Duration,
    private val autostart: Boolean = true,
) : ApplicationRunner,
    DisposableBean {
    private val log = LoggerFactory.getLogger(EngineRunner::class.java)
    private val scheduler =
        ThreadPoolTaskScheduler().apply {
            poolSize = 1
            setThreadNamePrefix("engine-cycle-")
            initialize()
        }

    override fun run(args: ApplicationArguments) {
        checkEntryThreshold()
        startup()
        if (autostart) {
            scheduler.scheduleWithFixedDelay({ tick() }, delay)
            log.info("engine started: mode={} rules={} ({}) cycle delay={}", mode, rules.version, rules.hash.take(12), delay)
        }
    }

    /**
     * 대사 보고를 남기고 첫 심장박동을 쓴다. 차이가 있으면 경고를 올리고 전체 정지(HALT)로 시작한다:
     * DB 비상 정지 상태에 이유와 함께 써 두므로, 사용자가 확인한 뒤 확인(confirm)과 함께 해제해야 풀린다.
     */
    fun startup(): ReconciliationReport {
        val report = reconcile.run()
        if (report.clean) {
            log.info("startup reconcile: clean")
        } else {
            val detail = report.mismatches.joinToString("; ")
            log.warn("startup reconcile: {} mismatch(es): {}", report.mismatches.size, detail)
            val now = clock.instant()
            val shown = detail.take(MAX_REASON_DETAIL)
            val count = report.mismatches.size
            val reason = "startup reconcile found $count mismatch(es); check them, then RESUME with confirm: $shown"
            val halt = KillSwitchState(KillLevel.HALT, reason.take(500), now, "db")
            // DB에 쓰지 못해도 정지로 시작한다: 메모리 정지를 들고 있다가 순환마다 다시 쓴다(쓰기에 성공하면 푼다).
            pending.state = halt
            writePendingHalt()
            runCatching {
                status.save(
                    EngineStatus(
                        mode,
                        halt,
                        now,
                        "startup reconcile mismatch: HALT",
                        alerts = listOf("startup reconcile mismatch: $detail"),
                    ),
                )
            }
        }
        heartbeat()
        return report
    }

    /** DB에 아직 쓰지 못한 시작 시 전체 정지를 다시 쓴다. 성공하면 메모리 정지를 푼다(이제 DB가 같은 상태를 말한다). */
    private fun writePendingHalt() {
        val halt = pending.state ?: return
        runCatching { killSwitchStore.write(halt.copy(source = "db"), "engine", clock.instant()) }
            .onSuccess { pending.state = null }
            .onFailure { log.error("could not write the HALT state (kept in memory, retrying): {}", it.javaClass.simpleName) }
    }

    /**
     * 규칙의 진입 확률 기준이 주 판정자의 판단 보류 기준값보다 낮으면 시작하지 않는다.
     * 기준값은 app이 DB에 남긴 값(없으면 가장 최근 판정에 저장된 값)이다. 둘 다 없으면 확인할 수 없으므로 시작은 하되
     * 상태에 이유를 남긴다(저장된 판단 보류 여부가 없는 판정은 어차피 매매에 쓰지 않는다).
     */
    fun checkEntryThreshold() {
        val threshold = runCatching { judgments.thresholdOf(rules.rules.primaryModel) }.getOrNull() ?: return
        TradingRulesLoader.thresholdProblem(rules.rules, threshold)?.let { throw IllegalStateException("Engine refuses to start: $it") }
    }

    /** 순환 한 번. 실패는 가두고 심장박동은 늘 쓴다. */
    fun tick() {
        writePendingHalt()
        try {
            cycle.run()
        } catch (e: Exception) {
            log.error("trading cycle failed: {}", e.javaClass.simpleName, e)
        }
        runCatching { heartbeat() }.onFailure { log.error("heartbeat failed: {}", it.javaClass.simpleName) }
    }

    fun heartbeat() {
        val now = clock.instant()
        val tossOn = quotes.enabled
        status.heartbeat(
            mode,
            now,
            EngineRuntime(
                rulesVersion = rules.version,
                rulesHash = rules.hash,
                tossConfigured = tossOn,
                entriesDisabledReason = entriesDisabledReason(tossOn),
                staleInputs = staleFlags(now),
            ),
        )
    }

    private fun entriesDisabledReason(tossOn: Boolean): String? {
        val reasons = mutableListOf<String>()
        if (!tossOn) reasons += "Toss credentials are not configured: no quotes, so no entries are placed"
        if (runCatching { judgments.thresholdOf(rules.rules.primaryModel) }.getOrNull() == null) {
            reasons +=
                "primary model threshold unknown (the app has not recorded one): only judgments with a stored withheld flag can be traded, exits still run"
        }
        pending.state?.let { reasons += "startup HALT could not be written to the database yet (kept in memory): ${it.reason}" }
        return reasons.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    private fun staleFlags(now: Instant): Map<String, Boolean> {
        fun stale(
            at: Instant?,
            limit: Duration,
        ) = at == null || Duration.between(at, now) > limit
        return linkedMapOf(
            "quotes" to stale(quotes.lastPriceFetchAt, rules.rules.staleness),
            "judgments" to stale(runCatching { judgments.latestJudgedAt(now) }.getOrNull(), rules.rules.staleness),
            "indicators" to stale(runCatching { judgments.latestNasdaqAt(now) }.getOrNull(), rules.rules.indicatorStaleness),
        )
    }

    override fun destroy() {
        scheduler.shutdown()
    }

    private companion object {
        const val MAX_REASON_DETAIL = 300
    }
}
